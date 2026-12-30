//! `zerohead sign-in`, `sign-out`, `devices` and `access`: the account of this computer from the
//! command line, for a computer without a screen (`plan/61` §3) and for the first trust of an
//! account from before (`plan/61` §10).
//!
//! The running server keeps the list and decides. These commands talk to it with the access file,
//! as an app beside it does, and to Connect for what the person signs in to.
//!
//! In the one case where the account has no trusted device yet, the commands are one themselves,
//! with keys of their own (`zerohead_server::command_device`). The server takes them out of the
//! list when another device may approve. No agent may use any of this.
//!
//! Nothing that Connect answers takes the place of a number that two people compared. Without one
//! this computer joins only a list whose first entry these commands signed themselves.

use std::io::{BufRead, Write};
use std::path::Path;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use serde::Serialize;
use serde::de::DeserializeOwned;
use zerohead_client::{ClientError, RpcClient};
use zerohead_core::rpc::Empty;
use zerohead_core::{
    AccountAttachParams, AccountBranch, AccountChooseBranchParams, AccountDetachParams,
    AccountHostOffer, AccountHostOfferParams, AccountLinkCredential, AccountLinkProblem,
    AccountState, AccountStatus, AccountTrustNewListParams, AccountWithdrawOfferParams, AgentsHold,
    AgentsHoldStatus, HoldReason, TrustEntriesParams, TrustEntriesResult, now_ms,
};
use zerohead_link::account::{
    self as service, AccountError, ApprovalKind, ApprovalState, base64url, from_base64url, hex,
};
use zerohead_link::{AccountSession, ConnectConfig};
use zerohead_server::command_device::{
    Change, CommandDevice, CommandDeviceError, ShownList, read_list,
};
use zerohead_server::connect_link::service_url;
use zerohead_trust::{
    Approval, Body, Entry, HostRecord, KeyId, Offer, RecoveryKey, TrustList, approval_number,
    commitment, new_recovery_code,
};

use crate::connect::{runtime, sign_in_elsewhere};
use crate::owner::safe;

/// Both sides of an approval ask the service this often (PROTOCOL.md §18.5).
const ASK_EVERY: Duration = Duration::from_secs(2);
/// A request lives ten minutes.
const APPROVAL_LIMIT: Duration = Duration::from_secs(10 * 60);
/// How long a command waits for the server here to take the commands' keys out of the list.
const GIVE_UP_LIMIT: Duration = Duration::from_secs(15);
/// How long signing out waits for the list from Connect when the one here cannot be read.
const LIST_LIMIT: Duration = Duration::from_secs(10);
const UNREADABLE: &str = "The list of your devices that zerohead has here cannot be read, so nobody can use this computer from elsewhere. Run `zerohead sign-in` to get it again.";
const ALARM: &str = "Do not try again right away. Different numbers can mean that someone is between your devices. Nothing changed";

/// The running zerohead here, signed in to as an app of this computer.
struct Local(RpcClient);

impl Local {
    async fn connect(home: &Path) -> Result<Self> {
        const NOT_RUNNING: &str = "zerohead does not run here. Start it first (`zerohead service install`, or `zerohead serve`).";
        match RpcClient::connect_here(home).await {
            Ok((client, ..)) => Ok(Self(client)),
            Err(ClientError::NotRunning | ClientError::ServerUnreachable { .. }) => {
                bail!("{NOT_RUNNING}")
            }
            Err(error) => Err(error.into()),
        }
    }

    async fn call<R: DeserializeOwned>(&self, method: &str, params: &impl Serialize) -> Result<R> {
        self.0
            .call_slow(method, params)
            .await
            .map_err(|error| match error {
                ClientError::Rpc { error, .. } => anyhow::anyhow!("{}", error.message),
                other => other.into(),
            })
    }

    async fn status(&self) -> Result<AccountStatus> {
        self.call("account.status", &Empty {}).await
    }

    async fn holds(&self) -> Result<Vec<AgentsHold>> {
        let held: AgentsHoldStatus = self.call("agents.hold_status", &Empty {}).await?;
        Ok(held.holds)
    }

    /// For [`CommandDevice::go_by`].
    fn newest(&self) -> impl Fn() -> NewestHere + Send + Sync + 'static {
        let client = self.0.clone();
        move || {
            let local = Self(client.clone());
            Box::pin(async move {
                let status = local.status().await.map_err(|_| CommandDeviceError::Here)?;
                let hash = |text: &Option<String>| service::hash_from_hex(text.as_deref()?);
                Ok(hash(&status.list_id).zip(hash(&status.head)))
            })
        }
    }

    /// The list that the server here keeps, checked again.
    async fn list(&self) -> Result<Option<TrustList>> {
        let mut entries: Vec<Vec<u8>> = Vec::new();
        loop {
            let after = (entries.len() as u32).checked_sub(1);
            let page: TrustEntriesResult = self
                .call("trust.entries", &TrustEntriesParams { after })
                .await?;
            let more = page.more && !page.entries.is_empty();
            for entry in page.entries {
                entries.push(from_base64url(&entry).context("the list cannot be read")?);
            }
            if !more {
                break;
            }
        }
        if entries.is_empty() {
            return Ok(None);
        }
        Ok(Some(TrustList::verify(entries.iter().map(Vec::as_slice))?))
    }
}

type NewestHere = std::pin::Pin<
    Box<
        dyn Future<Output = Result<Option<([u8; 32], [u8; 32])>, CommandDeviceError>>
            + Send
            + 'static,
    >,
>;

/// This computer has a list, and what is stored of it is not true.
fn is_unreadable(status: &AccountStatus) -> bool {
    status.list_id.is_some() && status.head.is_none()
}

fn no_agents() -> Result<()> {
    if std::env::var_os(crate::agent::SESSION_VAR).is_some() {
        bail!("an agent cannot use this command");
    }
    Ok(())
}

/// What the person types. Nothing when there is nobody to ask.
fn ask(question: &str) -> Result<String> {
    print!("{question} ");
    std::io::stdout().flush()?;
    let mut answer = String::new();
    std::io::stdin().lock().read_line(&mut answer)?;
    Ok(answer.trim().to_owned())
}

fn yes(question: &str) -> Result<bool> {
    let answer = ask(&format!("{question} [y/N]"))?.to_lowercase();
    Ok(matches!(answer.as_str(), "y" | "yes"))
}

/// Six digits as they are read out.
fn spaced(number: &str) -> String {
    let (first, last) = number.split_at(number.len() / 2);
    format!("{first} {last}")
}

fn refused(error: AccountError) -> anyhow::Error {
    if let AccountError::Refused { details, .. } = &error {
        let words = match details["reason"].as_str() {
            Some("computer_did_not_agree") => {
                "the computer did not say that this app is on it. Start again in the app on that computer"
            }
            Some("list_full") => {
                "the list of this account's devices is full. Devices can still be removed, but none can be added"
            }
            Some("clock") => {
                "the date on this computer is wrong, or your first try was more than a week ago. Check the date and run this again"
            }
            _ => "",
        };
        if !words.is_empty() {
            return anyhow::anyhow!("{words}");
        }
    }
    let words = match error.code() {
        Some("approval_waiting") => {
            "another device is waiting to be approved in this account. Finish or refuse that first"
        }
        Some("rate_limited") => "too many tries. Wait a while and try again",
        Some("plan_limit_exceeded") => {
            "the account has all the devices its plan allows. Remove one on a device of yours first"
        }
        Some("too_many_waiting_computers") => {
            "too many computers wait to be approved in this account. Try again tomorrow"
        }
        Some("invalid_code") => "that code is not right, or it is too old",
        Some("email_unavailable" | "email_failed") => "the email could not be sent",
        Some("list_moved") => "the account changed meanwhile. Run the command again",
        Some("approval_taken") => "another device is approving this one already",
        Some("list_exists") => {
            "the account got a trusted device meanwhile, so the recovery code that was shown here does not count. Run the command again"
        }
        _ => return anyhow::anyhow!("{error}"),
    };
    anyhow::anyhow!("{words}")
}

fn told(error: CommandDeviceError) -> anyhow::Error {
    match error {
        CommandDeviceError::Service(
            AccountError::Unauthenticated | AccountError::DeviceRemoved,
        ) => anyhow::anyhow!(
            "Connect no longer accepts this computer's commands. Run `zerohead sign-in` and approve this computer in the zerohead app on another device"
        ),
        CommandDeviceError::Service(error) => refused(error),
        other => other.into(),
    }
}

fn config(service: &str) -> Result<ConnectConfig> {
    let url = service_url(service).map_err(anyhow::Error::msg)?;
    ConnectConfig::new(url).context("the service address is not usable")
}

// `zerohead access`

pub fn access(home: &Path) -> Result<()> {
    no_agents()?;
    let file = std::fs::read_to_string(home.join(zerohead_server::ACCESS_FILE))
        .context("zerohead does not run here")?;
    println!("{}", file.trim_end());
    Ok(())
}

// `zerohead sign-in`

pub fn sign_in(home: &Path, url: Option<&str>) -> Result<()> {
    no_agents()?;
    runtime()?.block_on(async {
        let local = Local::connect(home).await?;
        let status = local.status().await?;
        let holds = local.holds().await?;
        let list = if is_unreadable(&status) {
            println!("The list of your devices that zerohead has here cannot be read. Signing in gets it again.");
            None
        } else {
            local.list().await?
        };
        // With other data on it this computer is another one for the list.
        let has_it = list
            .as_ref()
            .and_then(|list| list.host_of_server(&status.server_id))
            .is_some_and(|host| Some(&host.record.computer_id) == status.computer_id.as_ref());
        let here = status.state == AccountState::Attached
            && has_it
            // Restored data needs an entry of its own before its agents may start here.
            && !holds.iter().any(|hold| hold.reason == HoldReason::Restored)
            && status.link_problem.is_none();
        if here {
            println!(
                "This computer is signed in to {}.",
                plain_email(status.email.as_deref())
            );
            return Ok(());
        }
        if status.state == AccountState::Branch {
            bail!("there are two versions of the list of your devices. Run `zerohead devices choose` first");
        }
        if !holds.is_empty() && holds.iter().all(|hold| ends_with_sign_in(hold.reason)) {
            println!("The agents here are on hold. They start again when this computer is signed in.");
        }
        let address = url
            .or(status.service.as_deref())
            .unwrap_or(zerohead_server::DEFAULT_CONNECT_URL);
        let cfg = config(address)?;
        let session = sign_in_elsewhere(&cfg, "To sign in this computer").await?;
        let done = signed_in(home, &local, &status, &holds, &cfg, &session).await;
        if done.is_ok() {
            print_old_computers(&local, &status, &cfg, &session).await;
        }
        // The session was only for this. What stays is the computer's own credential.
        crate::connect::sign_out(&cfg, &session).await;
        done
    })
}

/// A computer that was linked before the account had a list goes by the old rule until somebody
/// signs in there. Said here because only a session may ask for the computers of the account.
async fn print_old_computers(
    local: &Local,
    before: &AccountStatus,
    cfg: &ConnectConfig,
    session: &AccountSession,
) {
    let Ok(Some(list)) = local.list().await else {
        return;
    };
    let Ok(computers) = service::linked_computers(cfg, &session.token).await else {
        return;
    };
    for computer in computers {
        // The place that this computer had until now is being given back.
        if Some(&computer.id) == before.computer_id.as_ref() {
            continue;
        }
        if list.host(&computer.id).is_none() && list.removed_host(&computer.id).is_none() {
            println!(
                "{} still works the old way. Run `zerohead sign-in` there.",
                plain(&computer.name)
            );
        }
    }
}

/// What holds the agents because of the account. The rest does not end when somebody signs in.
fn ends_with_sign_in(reason: HoldReason) -> bool {
    match reason {
        HoldReason::SignedOut
        | HoldReason::Removed
        | HoldReason::Closed
        | HoldReason::Elsewhere => true,
        HoldReason::Restored | HoldReason::Export => false,
    }
}

async fn signed_in(
    home: &Path,
    local: &Local,
    status: &AccountStatus,
    holds: &[AgentsHold],
    cfg: &ConnectConfig,
    session: &AccountSession,
) -> Result<()> {
    let me = service::me(cfg, &session.token).await.map_err(refused)?;
    let address = cfg.base_url.as_str().trim_end_matches('/').to_owned();
    let _lock = CommandDevice::lock(home)?;
    let mut device = CommandDevice::load(home)?
        .filter(|device| device.service == address && device.account_id == me.id);
    if let Some(device) = &mut device {
        device.go_by(local.newest());
    }
    let shown = read_list(cfg, &session.token, &me.id).await.map_err(told)?;
    let (list, entries) = match shown {
        None => {
            // Only the link itself, from before lists, shows that the account is that old.
            let linked = status.state == AccountState::None
                && status.service.as_deref() == Some(&address)
                && status.account_id.as_deref() == Some(&me.id);
            if !linked {
                bail!(
                    "{} has no trusted device yet. Sign in to the zerohead app on your phone or your computer first. Then run this again.",
                    plain_email(Some(&me.email))
                );
            }
            let mut first = first_trust(home, local, cfg, session, &me, device).await?;
            let shown = first.list(home, cfg).await.map_err(told)?;
            device = Some(first);
            shown
        }
        Some(shown) => match own_list(home, cfg, &mut device, &shown.0).await? {
            Some(own) => own,
            None => shown,
        },
    };
    let accepts = compare(status, &me.id, &list)?;
    ask_to_move(status, holds, &list)?;

    let mut trusted = device.filter(|device| device.right_in(&list) == Some(true));
    // A link from before lists may be of another account. That one keeps its place and its key.
    let anew = (status.account_id.as_ref()).is_some_and(|before| *before != me.id);
    let mut offer = host_offer(local, &address, anew).await?;
    let key = |offer: &AccountHostOffer| {
        from_base64url(&offer.host_key).context("the offer cannot be read")
    };
    if let Some(known) = with_key(&list, &key(&offer)?) {
        // The list has the key of this computer already. Unless these commands put it there,
        // nobody here said that a number matched, and it does not matter who shows this list.
        let own = trusted.as_ref().and_then(|device| device.keys.id());
        let ours = own.is_some() && added_by(&entries, known) == own;
        if ours && status.computer_id.as_ref() == Some(&known.computer_id) {
            // Only the last step did not happen.
            let link = link_credential(local).await?;
            return attach(local, address, &me, link, &entries, accepts, holds).await;
        }
        withdraw(local, &address, anew).await?;
        offer = host_offer(local, &address, anew).await?;
    }
    // A computer that the service knows with this key goes on as the same one.
    let known = status.service.as_deref() == Some(&address)
        && status.account_id.as_deref() == Some(&me.id)
        && status.host_key.as_ref() == Some(&offer.host_key);
    let host_key = key(&offer)?;
    let (computer_id, credential) = if known {
        link_credential(local).await?
    } else {
        // Only the device that made the reservation may sign for it.
        let bearer = trusted
            .as_ref()
            .map_or(session.token.as_str(), |device| device.keys.credential());
        let computer =
            service::reserve_computer(cfg, bearer, &offer.name, &host_key, &offer.server_id)
                .await
                .map_err(refused)?;
        (computer.computer_id.clone(), computer.credential.clone())
    };
    let host = HostRecord {
        server_id: offer.server_id,
        host_key: host_key
            .try_into()
            .map_err(|_| anyhow::anyhow!("the offer cannot be read"))?,
        computer_id: computer_id.clone(),
        epoch: offer.epoch,
        name: offer.name,
        platform: offer.platform,
        app: None,
    };
    let mut shown = false;
    let joined = match &mut trusted {
        Some(device) => add_own_computer(home, cfg, device, host).await,
        None => be_approved(cfg, &credential, &me.id, host, &mut shown).await,
    };
    let entries = match joined {
        Ok(entries) => entries,
        Err(error) => {
            // The service has seen what it could put into a list. No list may have it from now on.
            if shown && let Err(error) = withdraw(local, &address, anew).await {
                println!(
                    "zerohead here could not take back what it offered: {}.",
                    safe(&error.to_string())
                );
            }
            if !known {
                let _ = service::discard_computer(cfg, &credential).await;
            }
            return Err(error);
        }
    };
    let link = (computer_id, credential);
    attach(local, address, &me, link, &entries, accepts, holds).await?;
    if trusted.is_some() {
        println!();
        println!(
            "Until another device of yours may approve new ones, the commands on this computer do it."
        );
        println!("Every program you run here could do it too, also an agent, so do this next:");
        println!("sign in on your phone, and when it asks to be approved, run here:");
        println!("  zerohead devices approve --may-approve");
    }
    Ok(())
}

/// The list as these commands may use it, when they began it. When they did not, or are not in it
/// any more, `device` is gone and somebody else has to approve this computer.
async fn own_list(
    home: &Path,
    cfg: &ConnectConfig,
    device: &mut Option<CommandDevice>,
    shown: &TrustList,
) -> Result<Option<ShownList>> {
    let Some(own) = device else {
        return Ok(None);
    };
    if !own.began(shown) {
        if own.start().is_some() {
            println!(
                "The list of this account's devices was begun by another device, not by this computer. The recovery code that was shown here then does not count."
            );
        }
        *device = None;
        return Ok(None);
    }
    let settled = own.settle(home, cfg).await;
    let list = match settled {
        Ok(()) => own.list(home, cfg).await,
        Err(error) => Err(error),
    };
    match list {
        Ok(list) => Ok(Some(list)),
        Err(
            CommandDeviceError::Removed
            | CommandDeviceError::Service(
                AccountError::DeviceRemoved | AccountError::Unauthenticated,
            ),
        ) => {
            // The account session can still ask another device for approval. Leave the keys
            // and any signed change on disk until a verified list tells us more.
            println!(
                "Connect no longer accepts this computer's commands. Approve this computer in the zerohead app on another device."
            );
            *device = None;
            Ok(None)
        }
        Err(error) => Err(told(error)),
    }
}

fn with_key<'a>(list: &'a TrustList, key: &[u8]) -> Option<&'a HostRecord> {
    let mut hosts = list.hosts().iter().map(|host| &host.record);
    hosts.find(|host| host.host_key[..] == *key)
}

/// Who signed the first entry with this computer and this key.
fn added_by(entries: &[Vec<u8>], wanted: &HostRecord) -> Option<KeyId> {
    entries.iter().find_map(|entry| {
        let entry = Entry::parse(entry).ok()?.entry;
        matches!(&entry.body, Body::Host(host)
            if host.computer_id == wanted.computer_id && host.host_key == wanted.host_key)
        .then_some(entry.signer)
    })
}

/// The ID and the credential of this computer.
async fn link_credential(local: &Local) -> Result<(String, String)> {
    let link: AccountLinkCredential = local.call("account.link_credential", &Empty {}).await?;
    Ok((link.computer_id.clone(), link.credential.clone()))
}

async fn withdraw(local: &Local, service: &str, anew: bool) -> Result<()> {
    let over = AccountWithdrawOfferParams {
        service: service.to_owned(),
        anew: anew.then_some(true),
    };
    let Empty {} = local.call("account.withdraw_offer", &over).await?;
    Ok(())
}

/// Agents run in one place. When another computer has this data and runs them, they stop there.
fn ask_to_move(status: &AccountStatus, holds: &[AgentsHold], list: &TrustList) -> Result<()> {
    let restored = holds.iter().any(|hold| hold.reason == HoldReason::Restored);
    let other = list
        .host_of_server(&status.server_id)
        .map(|host| &host.record)
        .filter(|host| Some(&host.computer_id) != status.computer_id.as_ref())
        // With the number this data has itself it is this computer, from before it signed out.
        .filter(|host| restored || host.epoch > status.epoch);
    let Some(other) = other else {
        return Ok(());
    };
    println!(
        "{} is in your account with the same companies and agents as this computer.",
        plain(&other.name)
    );
    println!("They can work in one place only. When this computer is let in, they stop there.");
    if !yes("Move them to this computer?")? {
        bail!("nothing changed");
    }
    Ok(())
}

async fn host_offer(local: &Local, service: &str, anew: bool) -> Result<AccountHostOffer> {
    let ask = AccountHostOfferParams {
        service: service.to_owned(),
        // The commands are no app that joins the computer.
        app: None,
        anew: anew.then_some(true),
    };
    local.call("account.host_offer", &ask).await
}

/// `computer` is the ID and the credential, and `accepts` what the person at this computer agreed
/// to, which is told only now, when the number has matched too.
async fn attach(
    local: &Local,
    service: String,
    me: &service::Me,
    computer: (String, String),
    entries: &[Vec<u8>],
    accepts: Option<AccountTrustNewListParams>,
    held: &[AgentsHold],
) -> Result<()> {
    if let Some(accepts) = accepts {
        let _: AccountStatus = local.call("account.trust_new_list", &accepts).await?;
    }
    let params = AccountAttachParams {
        service,
        account_id: me.id.clone(),
        email: me.email.clone(),
        computer_id: computer.0,
        credential: computer.1,
        entries: entries.iter().map(|entry| base64url(entry)).collect(),
    };
    let now: AccountStatus = local.call("account.attach", &params).await?;
    println!(
        "This computer is signed in to {}.",
        plain_email(Some(&me.email))
    );
    if !held.is_empty() {
        println!("{}", agents_now(&local.holds().await?));
    }
    print_old_devices(&now);
    Ok(())
}

fn agents_now(holds: &[AgentsHold]) -> String {
    let because = |hold: &AgentsHold| match hold.reason {
        HoldReason::SignedOut => "this computer is signed out",
        HoldReason::Removed => "this computer was removed from the account",
        HoldReason::Closed => "the account was deleted",
        HoldReason::Elsewhere => "another computer runs them now",
        HoldReason::Restored => "this data came from a saved file",
        HoldReason::Export => "a file with everything is being saved",
    };
    match holds.first() {
        None => "Its agents work.".to_owned(),
        Some(first) => format!("Its agents are on hold, because {}.", because(first)),
    }
}

fn print_old_devices(status: &AccountStatus) {
    if status.devices_from_before.is_empty() {
        return;
    }
    println!("These devices from before can still use this computer, with every right:");
    for device in &status.devices_from_before {
        println!("  {}", plain(&device.name));
        // The relay takes no such ID any more, but an earlier version kept what came.
        let end = if device.connect_device_id.starts_with('-') {
            "-- "
        } else {
            ""
        };
        println!(
            "    to turn it away: zerohead connect refuse {end}{}",
            safe(&device.connect_device_id)
        );
    }
}

/// A computer that was used with another account or list asks before it changes sides. What the
/// person accepts, if there is something to accept.
fn compare(
    status: &AccountStatus,
    account_id: &str,
    list: &TrustList,
) -> Result<Option<AccountTrustNewListParams>> {
    let list_id = hex(&list.id());
    let Some(before) = &status.belongs_to else {
        return Ok(None);
    };
    let same = before.account_id == account_id
        && before
            .list_id
            .as_ref()
            .is_none_or(|before| *before == list_id);
    let newest = before.head.as_deref().and_then(service::hash_from_hex);
    let goes_on = newest.is_none_or(|head| list.knows(&head));
    if same && goes_on {
        return Ok(None);
    }
    println!(
        "{}",
        if same {
            "This computer has seen another version of the list of your devices than the one it gets now."
        } else if before.account_id == account_id {
            "Someone started this account again, so it has a new list of devices. Go on only if that was you."
        } else {
            "This computer was used with another account before. Everything on it will belong to the new one."
        }
    );
    println!("These devices are in the account now:");
    print_devices(list, None);
    if !yes("Trust this list?")? {
        bail!("nothing changed");
    }
    Ok(Some(AccountTrustNewListParams {
        account_id: account_id.to_owned(),
        list_id,
    }))
}

/// The first entry of the list of an account from before: with the link this computer has, the
/// signed-in person, and an address that is confirmed.
async fn first_trust(
    home: &Path,
    local: &Local,
    cfg: &ConnectConfig,
    session: &AccountSession,
    me: &service::Me,
    device: Option<CommandDevice>,
) -> Result<CommandDevice> {
    println!(
        "{} has no trusted device yet. This computer becomes the first one.",
        plain_email(Some(&me.email))
    );
    if !me.email_confirmed
        && service::send_email_code(cfg, &session.token)
            .await
            .map_err(refused)?
    {
        println!("We sent six digits to {}.", plain_email(Some(&me.email)));
        let code = ask("The digits:")?;
        service::confirm_email(cfg, &session.token, &code)
            .await
            .map_err(refused)?;
    }
    let link: AccountLinkCredential = local.call("account.link_credential", &Empty {}).await?;
    let mut device = match device {
        Some(device) if device.start().is_some() => device,
        device => {
            ask_about_computers(cfg, session).await?;
            sign_start(home, cfg, me, device)?
        }
    };
    let start = device.start().context("the saved entry cannot be read")?;
    match service::start_trust(
        cfg,
        &session.token,
        &start,
        &device.keys.credential_hash(),
        Some(&link.credential),
    )
    .await
    {
        Ok(_) => Ok(device),
        Err(error) => {
            // This entry begins no list, so the next one is signed anew. The keys stay: nobody
            // signed that it was refused. After any other answer the same entry is sent again.
            if error.definite() && error.code() == Some("entry_refused") && device.is_settled() {
                device.set_start(None);
                device.save(home)?;
                bail!(
                    "{}. The recovery code that was shown here does not count, and you get a new one the next time",
                    refused(error)
                );
            }
            Err(refused(error))
        }
    }
}

/// Whoever knew the password could link a computer, and all of them stay (PROTOCOL.md §18.3).
async fn ask_about_computers(cfg: &ConnectConfig, session: &AccountSession) -> Result<()> {
    let computers = service::linked_computers(cfg, &session.token)
        .await
        .map_err(refused)?;
    println!("These computers are linked to your account now:");
    for computer in &computers {
        println!("  {}", plain(&computer.name));
    }
    if !yes("Are they all yours?")? {
        bail!(
            "nothing changed. Unlink the one that is not yours at {}, and change your password there. Then run this again",
            cfg.base_url.as_str().trim_end_matches('/')
        );
    }
    Ok(())
}

/// Shows the recovery code and signs the first entry, which is kept from then on.
fn sign_start(
    home: &Path,
    cfg: &ConnectConfig,
    me: &service::Me,
    device: Option<CommandDevice>,
) -> Result<CommandDevice> {
    let code = new_recovery_code();
    println!();
    println!("This is your recovery code. It is the way back when all your devices are gone.");
    println!("Write it down now. It is shown only this once, and nobody can send it to you.");
    println!();
    println!("  {}", code.as_str());
    println!();
    let last = &code[code.len() - 5..];
    while !ask("Type its last five characters:")?.eq_ignore_ascii_case(last) {
        if !yes("That is not right. Try again?")? {
            bail!("nothing changed");
        }
    }

    let mut device = device.unwrap_or_else(|| {
        let address = cfg.base_url.as_str().trim_end_matches('/');
        CommandDevice::new(address.to_owned(), me.id.clone())
    });
    let mut name = service::plain_name(&zerohead_runner::platform::computer_name());
    while name.len() > 100 {
        name.pop();
    }
    let record = device
        .keys
        .record(&format!("{name} (commands)"), std::env::consts::OS)
        .context("the keys cannot be used")?;
    let recovery = RecoveryKey::from_code(&code, &me.id, &record.id());
    let recovery = recovery.context("the code cannot be used")?;
    let start = Entry {
        number: 0,
        previous: [0; 32],
        at: now_ms() as u64,
        signer: record.id(),
        body: Body::Start {
            account_id: me.id.clone(),
            service: device.service.clone(),
            device: record,
            recovery_key: recovery.public_key(),
        },
    };
    let start = device
        .keys
        .sign(&start)
        .context("the keys cannot be used")?;
    TrustList::start(&start)?;
    // Before the service has it: a list whose only keys are lost helps nobody.
    device.set_start(Some(&start));
    device.save(home)?;
    Ok(device)
}

/// The command line may approve, so it signs for this computer itself.
async fn add_own_computer(
    home: &Path,
    cfg: &ConnectConfig,
    device: &mut CommandDevice,
    host: HostRecord,
) -> Result<Vec<Vec<u8>>> {
    for _ in 0..3 {
        let (list, _) = device.list(home, cfg).await.map_err(told)?;
        let host = HostRecord {
            epoch: epoch_for(&list, &host)?,
            ..host.clone()
        };
        let bodies = vec![Body::Host(host)];
        if device
            .publish(home, cfg, Change::Entries, &list, bodies)
            .await
            .map_err(told)?
        {
            return Ok(device.list(home, cfg).await.map_err(told)?.1);
        }
    }
    Err(CommandDeviceError::Moves.into())
}

/// The epoch of the entry for this computer: its own when it is only named again, for an app that
/// joins it, else the one the list asks for, or the offered one in a list that does not know the
/// server (PROTOCOL.md §17.3, §17.5).
fn epoch_for(list: &TrustList, host: &HostRecord) -> Result<u32> {
    if list.host_of_server(&host.server_id).is_some_and(|known| {
        let known = &known.record;
        known.computer_id == host.computer_id
            && known.host_key == host.host_key
            && known.epoch == host.epoch
    }) {
        return Ok(host.epoch);
    }
    let next = list
        .next_epoch(&host.server_id)
        .context("this computer cannot be added any more")?;
    Ok(if next == 1 { host.epoch } else { next })
}

/// Asks a trusted device to let this computer in (PROTOCOL.md §17.5, as N). `shown` says
/// afterwards whether the service has seen the offer.
async fn be_approved(
    cfg: &ConnectConfig,
    credential: &str,
    account_id: &str,
    host: HostRecord,
    shown: &mut bool,
) -> Result<Vec<Vec<u8>>> {
    let offer = Offer {
        device: None,
        host: Some(host.clone()),
    }
    .encode();
    let mut random = [0u8; 32];
    getrandom::fill(&mut random)?;
    let asked = service::ask_approval(
        cfg,
        credential,
        &commitment(&offer, &random),
        ApprovalKind::Host,
        &host.name,
        &host.platform,
    )
    .await
    .map_err(refused)?;
    let ticket = asked.ticket();
    println!("Now open zerohead on a device that is in your account, and approve this computer.");
    let approved = async {
        // What came first counts. The number is made from it and from nothing that comes later.
        let approval = wait_for(cfg, ticket, None, |mine| mine.approval).await?;
        let (list, entries) = shown_list(cfg, credential, account_id).await?;
        let approver = list
            .device(&approval.approver)
            .filter(|device| device.may_approve);
        let Some(approver) = approver
            .filter(|_| list.id() == approval.list_id && list.knows(&approval.head))
        else {
            bail!("the device that wants to approve is not in the list the service shows. Nothing changed");
        };
        println!(
            "The list of this account's devices exists since {}.",
            day(&entries)
        );
        println!(
            "{} approves this computer. It shows a number.",
            plain(&approver.record.name)
        );
        *shown = true;
        service::reveal_approval(cfg, ticket, &offer, &random, None)
            .await
            .map_err(refused)?;
        let number = spaced(&approval_number(&offer, &random, &approval));
        if !yes(&format!("Is it {number}? Do they match?"))? {
            bail!("{ALARM}");
        }
        service::confirm_approval(cfg, ticket)
            .await
            .map_err(refused)?;
        println!("Now press the same on the other device.");
        wait_for(cfg, ticket, Some(&approval), |mine| {
            (mine.state == ApprovalState::Approved).then_some(())
        })
        .await?;
        let (list, entries) = shown_list(cfg, credential, account_id).await?;
        check_approved(&list, &entries, &approval, &host)?;
        Ok(entries)
    }
    .await;
    if approved.is_err() {
        let _ = service::cancel_approval(cfg, ticket).await;
    }
    approved
}

/// The account's list. A short outage is waited for, because in the middle of an approval it would
/// mean to begin again.
async fn shown_list(cfg: &ConnectConfig, credential: &str, account_id: &str) -> Result<ShownList> {
    let mut tries = 0;
    loop {
        match read_list(cfg, credential, account_id).await {
            Ok(shown) => return shown.context("the account has no list"),
            Err(CommandDeviceError::Service(AccountError::Unreachable)) if tries < 15 => tries += 1,
            Err(error) => return Err(told(error)),
        }
        tokio::time::sleep(ASK_EVERY).await;
    }
}

/// The day a list began, as the device that began it had it.
fn day(entries: &[Vec<u8>]) -> String {
    entries
        .first()
        .and_then(|start| Entry::parse(start).ok())
        .and_then(|read| jiff::Timestamp::from_millisecond(read.entry.at as i64).ok())
        .map(|at| {
            let here = at.to_zoned_datetime(jiff::tz::TimeZone::system());
            here.strftime("%-d %B %Y").to_string()
        })
        .unwrap_or_else(|| "a day that cannot be read".to_owned())
}

/// Step 6 of PROTOCOL.md §17.5: the list is the one the two numbers were made from, and the
/// device that showed the number is the one that let this computer in.
fn check_approved(
    list: &TrustList,
    entries: &[Vec<u8>],
    approval: &Approval,
    host: &HostRecord,
) -> Result<()> {
    if list.id() != approval.list_id
        || !list.knows(&approval.head)
        || list.host(&host.computer_id).is_none()
        || added_by(entries, host) != Some(approval.approver)
    {
        bail!("the service showed another list than the device that approved. {ALARM}");
    }
    Ok(())
}

/// Asks about the own request until it says what is waited for. `first` is what the approving
/// device sent, once it is known: any other answer ends the request.
async fn wait_for<T>(
    cfg: &ConnectConfig,
    ticket: &str,
    first: Option<&Approval>,
    ready: impl Fn(service::MyApproval) -> Option<T>,
) -> Result<T> {
    let deadline = tokio::time::Instant::now() + APPROVAL_LIMIT;
    while tokio::time::Instant::now() < deadline {
        match service::my_approval(cfg, ticket).await {
            Ok(mine) => {
                match mine.state {
                    ApprovalState::Refused => bail!("the other device refused this computer"),
                    ApprovalState::Expired => break,
                    ApprovalState::Cancelled => bail!("the request was taken back"),
                    _ => {}
                }
                if first.is_some() && mine.approval.as_ref() != first {
                    bail!("the service changed what the other device sent. {ALARM}");
                }
                if let Some(ready) = ready(mine) {
                    return Ok(ready);
                }
            }
            Err(AccountError::Unreachable) => {}
            Err(error) => return Err(refused(error)),
        }
        tokio::time::sleep(ASK_EVERY).await;
    }
    bail!("nobody approved this computer in ten minutes. Run the command again")
}

// `zerohead devices`

pub fn devices(home: &Path) -> Result<()> {
    no_agents()?;
    runtime()?.block_on(async {
        let local = Local::connect(home).await?;
        let status = local.status().await?;
        if is_unreadable(&status) {
            println!("{}", plain_email(status.email.as_deref()));
            println!("{UNREADABLE}");
            return Ok(());
        }
        let Some(list) = local.list().await? else {
            println!("This computer is not signed in to an account. `zerohead sign-in` does that.");
            return Ok(());
        };
        println!("{}", plain_email(status.email.as_deref()));
        match status.state {
            AccountState::Removed => println!("This computer was removed from the account."),
            AccountState::Closed => println!("This account was deleted."),
            AccountState::NewList => println!(
                "The account has a new list of devices. If you started it again, run `zerohead sign-in`."
            ),
            AccountState::Branch => println!(
                "There are two versions of the list of your devices. Only devices in both can connect until you run `zerohead devices choose`."
            ),
            AccountState::Attached | AccountState::None => {}
        }
        if status.runs_elsewhere {
            println!("Another computer runs these agents now. `zerohead sign-in` moves them back here.");
        }
        if status.link_problem == Some(AccountLinkProblem::Missing) {
            println!("The sign-in of this computer is gone, so nobody can use it from elsewhere. Run `zerohead sign-in`.");
        }
        print_devices(&list, status.computer_id.as_deref());
        print_old_devices(&status);
        if status.commands_may_approve {
            println!("The commands on this computer may approve devices, and so could every program you run here, also an agent.");
            println!("That ends by itself when another device of yours may approve. To add one: zerohead devices approve --may-approve");
        }
        Ok(())
    })
}

/// The person at this computer chooses one of two versions of the list (PROTOCOL.md §17.3).
pub fn choose(home: &Path) -> Result<()> {
    no_agents()?;
    runtime()?.block_on(async {
        let local = Local::connect(home).await?;
        let branches = local.status().await?.branches;
        let [first, second] = branches.as_slice() else {
            println!("There is only one version of the list of your devices.");
            return Ok(());
        };
        println!("There are two versions of the list of your devices. One of them is not true.");
        println!("It can come from a device that you removed. Choose the one that is right.");
        for (number, (one, other)) in [(1, (first, second)), (2, (second, first))] {
            println!("Version {number}:");
            print_version(one, other);
        }
        let head = match ask("Which one is right, 1 or 2?")?.as_str() {
            "1" => first.head.clone(),
            "2" => second.head.clone(),
            _ => bail!("nothing changed"),
        };
        let _: AccountStatus = local
            .call("account.choose_branch", &AccountChooseBranchParams { head })
            .await?;
        println!("This computer goes by that version now.");
        println!("{}", agents_now(&local.holds().await?));
        Ok(())
    })
}

fn print_version(one: &AccountBranch, other: &AccountBranch) {
    for device in &one.devices {
        let known = other
            .devices
            .iter()
            .find(|known| known.key_id == device.key_id);
        let note = match (known, device.may_approve) {
            (None, true) => ", only in this version, may approve others",
            (None, false) => ", only in this version",
            (Some(_), true) => ", may approve others",
            (Some(_), false) => "",
        };
        println!(
            "  {} ({}){note}",
            plain(&device.name),
            plain(&device.platform)
        );
    }
    for computer in &one.computers {
        println!("  {}, runs agents", plain(computer));
    }
    if one.account_closed {
        println!("  In this version your account was deleted.");
    } else if one.runs_elsewhere {
        println!("  In this version another computer runs the agents of this one.");
    } else if one.computer_removed {
        println!("  In this version this computer was removed from the account.");
    }
    if one.stops_agents {
        println!("  If you choose it, the agents here stop.");
    }
}

/// An address that the service named.
fn plain_email(email: Option<&str>) -> String {
    let shown = service::plain_name(email.unwrap_or_default());
    if shown.trim().is_empty() {
        "your account".to_owned()
    } else {
        shown
    }
}

/// A name that somebody else chose.
fn plain(name: &str) -> String {
    let shown = service::plain_name(name);
    if shown.trim().is_empty() {
        "A device without a name".to_owned()
    } else {
        shown
    }
}

fn print_devices(list: &TrustList, here: Option<&str>) {
    for device in list.devices() {
        let right = if device.may_approve {
            ", may approve others"
        } else {
            ""
        };
        println!(
            "  {} ({}){right}",
            plain(&device.record.name),
            plain(&device.record.platform)
        );
    }
    for host in list.hosts() {
        let here = if here == Some(&host.record.computer_id) {
            ", this computer"
        } else {
            ""
        };
        println!(
            "  {} ({}), runs agents{here}",
            plain(&host.record.name),
            plain(&host.record.platform)
        );
    }
}

/// Lets a device in (PROTOCOL.md §17.5, as T), as long as the commands are a trusted device.
pub fn approve(home: &Path, may_approve: bool) -> Result<()> {
    const ELSEWHERE: &str =
        "approve new devices on your phone, or in the zerohead app on your computer";
    no_agents()?;
    runtime()?.block_on(async {
        let local = Local::connect(home).await?;
        let lock = CommandDevice::lock(home)?;
        let Some(mut device) = CommandDevice::load(home)? else {
            bail!("{ELSEWHERE}");
        };
        let status = local.status().await?;
        if is_unreadable(&status) {
            bail!("{UNREADABLE}");
        }
        if matches!(
            status.state,
            AccountState::None | AccountState::Removed | AccountState::Closed
        ) {
            bail!("this computer is not signed in to your account. Run `zerohead sign-in` first, and then this again");
        }
        if status.state == AccountState::Branch {
            bail!("there are two versions of the list of your devices. Run `zerohead devices choose` first");
        }
        device.go_by(local.newest());
        let cfg = config(&device.service)?;
        match device.settle(home, &cfg).await {
            Err(CommandDeviceError::Removed) => bail!("{ELSEWHERE}"),
            settled => settled.map_err(told)?,
        }
        let credential = device.keys.credential().to_owned();
        let (list, _) = device.list(home, &cfg).await.map_err(told)?;
        if device.right_in(&list) != Some(true) {
            bail!("{ELSEWHERE}");
        }
        // The server here may know more of the list than these commands saw.
        if let Some(ours) = local.list().await?
            && (ours.id() != list.id() || !list.knows(&ours.head()))
        {
            bail!("Connect shows another list of devices than the one zerohead here has. Someone may be between your devices. Nothing changed");
        }

        println!("Waiting for a device that asks to be approved. Sign in on it now.");
        let asked = wait_for_request(&cfg, &credential, |asked| Ok(asked.cloned())).await?;
        // The first one counts: the device is bound to its keys before it sees anything of ours.
        let promised = asked.commitment().context("the request cannot be read")?;
        let started = asked.state == ApprovalState::Waiting;
        println!("A device wants to join your account.");
        if !started || !yes("Did you just start that?")? {
            service::refuse_approval(&cfg, &credential, &asked.id)
                .await
                .map_err(refused)?;
            if !started {
                bail!("that request had begun before. Start again on the new device");
            }
            bail!("refused. If it was not you, someone may know your password");
        }
        let let_in = let_in(
            home,
            &cfg,
            &mut device,
            list,
            &asked.id,
            &promised,
            may_approve,
        )
        .await;
        // Not while it is unknown whether the approval went through.
        if let_in.is_err() && device.is_settled() {
            let _ = service::refuse_approval(&cfg, &credential, &asked.id).await;
        }
        let another = let_in?;
        drop((device, lock));
        if another {
            wait_for_give_up(&local).await?;
        }
        Ok(())
    })
}

/// Another device may approve now, so the server takes the commands' keys out of the list.
async fn wait_for_give_up(local: &Local) -> Result<()> {
    let _ = local.call::<AccountStatus>("account.sync", &Empty {}).await;
    let deadline = tokio::time::Instant::now() + GIVE_UP_LIMIT;
    while local.status().await?.commands_may_approve {
        if tokio::time::Instant::now() >= deadline {
            println!(
                "The commands on this computer may still approve devices too. zerohead ends that as soon as it reaches Connect."
            );
            return Ok(());
        }
        tokio::time::sleep(Duration::from_millis(200)).await;
    }
    println!(
        "The commands on this computer cannot approve devices any more. Your new device does it now."
    );
    Ok(())
}

/// Waits until the account's one request says what is waited for.
async fn wait_for_request<T>(
    cfg: &ConnectConfig,
    credential: &str,
    ready: impl Fn(Option<&service::WaitingApproval>) -> Result<Option<T>>,
) -> Result<T> {
    let deadline = tokio::time::Instant::now() + APPROVAL_LIMIT;
    while tokio::time::Instant::now() < deadline {
        match service::waiting_approval(cfg, credential).await {
            Ok(asked) => {
                if let Some(ready) = ready(asked.as_ref())? {
                    return Ok(ready);
                }
            }
            Err(AccountError::Unreachable) => {}
            Err(error) => return Err(refused(error)),
        }
        tokio::time::sleep(ASK_EVERY).await;
    }
    bail!("nothing happened for ten minutes. Run the command again")
}

/// Whether the new device may approve others now.
async fn let_in(
    home: &Path,
    cfg: &ConnectConfig,
    device: &mut CommandDevice,
    list: TrustList,
    id: &str,
    promised: &[u8; 32],
    may_approve: bool,
) -> Result<bool> {
    let credential = device.keys.credential().to_owned();
    let mut random = [0u8; 32];
    getrandom::fill(&mut random)?;
    let approval = Approval {
        random,
        list_id: list.id(),
        head: list.head(),
        approver: device.keys.id().context("the keys cannot be used")?,
    };
    service::open_approval(
        cfg,
        &credential,
        id,
        &random,
        &approval.list_id,
        &approval.head,
    )
    .await
    .map_err(refused)?;
    // The service may change its answers. Anything other than what was seen first ends it.
    let unchanged = |asked: Option<&service::WaitingApproval>| {
        let Some(asked) = asked.filter(|asked| asked.id == id) else {
            bail!("the request is over. Start again on the new device");
        };
        if asked.commitment().as_ref() != Some(promised) || asked.opened_with() != Some(approval) {
            bail!("the service changed the request on the way. {ALARM}");
        }
        Ok(asked.clone())
    };
    let shown =
        wait_for_request(cfg, &credential, |asked| Ok(unchanged(asked)?.revealed())).await?;
    let (bytes, theirs) = &shown;
    if commitment(bytes, theirs) != *promised {
        bail!("the new device showed other keys than it promised. {ALARM}");
    }
    let number = spaced(&approval_number(bytes, theirs, &approval));
    let offer = Offer::parse(bytes).context("the request cannot be read")?;
    let new_app = offer.device.as_ref().map(|new| new.id());
    if let Some(host) = &offer.host
        && host.app.is_some()
        && host.app != new_app
    {
        bail!("the computer in the request belongs to another device. Refused");
    }
    if let Some(new) = &offer.device {
        println!("It is {} ({}).", plain(&new.name), plain(&new.platform));
        if may_approve {
            println!("It will be able to approve and remove devices, like this computer now.");
        }
    }
    if let Some(host) = &offer.host {
        let known = list.host_of_server(&host.server_id);
        if let Some(known) = known.filter(|known| known.record.computer_id == host.computer_id) {
            // The name in the list, not the one in the request.
            println!(
                "It is the app of {}, which is in your account already.",
                plain(&known.record.name)
            );
        } else {
            println!(
                "It adds a computer that runs agents: {} ({}).",
                plain(&host.name),
                plain(&host.platform)
            );
        }
        if let Some(old) = known.filter(|old| old.record.computer_id != host.computer_id) {
            println!("It takes the place of {}.", plain(&old.record.name));
        }
    }
    println!("The new device shows a number.");
    if !yes(&format!("Is it {number}? Do they match?"))? {
        bail!("{ALARM}");
    }
    println!("Now press the same on the new device.");
    wait_for_request(cfg, &credential, |asked| {
        let asked = unchanged(asked)?;
        if asked.revealed().as_ref() != Some(&shown) {
            bail!("the service changed the request on the way. {ALARM}");
        }
        Ok((asked.state == ApprovalState::Confirmed).then_some(()))
    })
    .await?;

    // Once more when an entry came in between.
    for _ in 0..3 {
        let (list, _) = device.list(home, cfg).await.map_err(told)?;
        if list.id() != approval.list_id || !list.knows(&approval.head) {
            bail!("the account was started again meanwhile");
        }
        let mut bodies = Vec::new();
        if let Some(new) = &offer.device
            && list.device(&new.id()).is_none()
        {
            bodies.push(Body::Device {
                device: new.clone(),
                may_approve,
                replaces: None,
            });
        }
        if let Some(host) = &offer.host {
            let epoch = epoch_for(&list, host)?;
            bodies.push(Body::Host(HostRecord {
                epoch,
                ..host.clone()
            }));
        }
        let what = Change::Approve(id.to_owned());
        if device
            .publish(home, cfg, what, &list, bodies)
            .await
            .map_err(told)?
        {
            println!("It is in.");
            return Ok(may_approve && offer.device.is_some());
        }
    }
    Err(CommandDeviceError::Moves.into())
}

// `zerohead sign-out`

pub fn sign_out(home: &Path, stop_agents: Option<bool>) -> Result<()> {
    no_agents()?;
    runtime()?.block_on(async {
        let local = Local::connect(home).await?;
        let status = local.status().await?;
        let Some(computer_id) = &status.computer_id else {
            if status.link_problem == Some(AccountLinkProblem::LeftOver) {
                // Only the file is left. What holds the agents stays as it is.
                let holds = local.holds().await?;
                let stop_agents = holds.iter().any(|hold| hold.reason == HoldReason::SignedOut);
                let now = detach(&local, stop_agents).await?;
                print_left_over(home, &now);
            }
            println!("This computer is not signed in to an account.");
            return Ok(());
        };
        let _lock = CommandDevice::lock(home)?;
        let mut device = CommandDevice::load(home)?.filter(|device| {
            status.service.as_ref() == Some(&device.service)
                && status.account_id.as_ref() == Some(&device.account_id)
        });
        if let Some(device) = &mut device {
            device.go_by(local.newest());
        }
        // Nobody has to stay signed in because of a list that cannot be read here.
        let list = if is_unreadable(&status) {
            println!("The list of your devices that zerohead has here cannot be read.");
            match &mut device {
                Some(device) => match config(&device.service) {
                    Ok(cfg) => {
                        let shown = tokio::time::timeout(LIST_LIMIT, device.list(home, &cfg));
                        let shown = shown.await.ok().and_then(|shown| shown.ok());
                        shown.map(|(list, _)| list)
                    }
                    Err(_) => None,
                },
                None => None,
            }
        } else {
            local.list().await?
        };
        let mut device = device.filter(|device| {
            list.as_ref()
                .is_some_and(|list| device.right_in(list).is_some())
        });
        if let (Some(list), Some(device)) = (&list, &device)
            && list.trusted() == 1
            && device.right_in(list) == Some(true)
        {
            println!("This computer is the only one that can approve devices in your account.");
            println!("Until you sign in here again, only your recovery code can add another one.");
            if !yes("Sign out anyway?")? {
                bail!("nothing changed");
            }
        }
        let stop_agents = match stop_agents {
            Some(stop) => stop,
            None => !yes("Should your agents here go on working?")?,
        };
        let mut kept = false;
        let removed = match &mut device {
            Some(device) => {
                let cfg = config(&device.service)?;
                match device
                    .leave(home, &cfg, Some((computer_id, stop_agents)))
                    .await
                    .map_err(told)
                {
                    Ok(gone) => {
                        kept = !gone;
                        // Not because the service said yes. Keys that stay are of no use then.
                        if gone && device.is_out(home, &cfg).await.is_ok_and(|out| out) {
                            CommandDevice::forget(home)?;
                        }
                        true
                    }
                    Err(error) => {
                        println!(
                            "The list of your devices could not be changed: {}.",
                            safe(&error.to_string())
                        );
                        false
                    }
                }
            }
            None => status.list_id.is_none(),
        };
        let now = detach(&local, stop_agents).await?;
        println!("This computer is signed out. Its companies and files are still here.");
        println!("{}", agents_now(&local.holds().await?));
        print_left_over(home, &now);
        if kept {
            println!("The commands on this computer keep their keys, because no other device of yours can approve new ones.");
            println!("Every program you run here could use them, also an agent. They go when you sign in here again and another device may approve.");
        }
        if !removed {
            println!(
                "It is still in the list of your devices. Remove it on your phone, under Account and devices."
            );
        }
        Ok(())
    })
}

async fn detach(local: &Local, stop_agents: bool) -> Result<AccountStatus> {
    local
        .call("account.detach", &AccountDetachParams { stop_agents })
        .await
}

fn print_left_over(home: &Path, status: &AccountStatus) {
    if status.link_problem == Some(AccountLinkProblem::LeftOver) {
        println!(
            "The file with its old sign-in could not be deleted. It lets nobody in. Delete it yourself: {}",
            zerohead_server::connect_link::path(home).display()
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_name_and_a_number_are_shown_plainly() {
        assert_eq!(plain("\u{200b} "), "A device without a name");
        assert_eq!(plain("Zoë’s PC"), "Zoë’s PC");
        assert_eq!(spaced("012345"), "012 345");
    }
}
