//! `zerohead sign-in`, `sign-out`, `devices` and `access`: the account of this computer from the
//! command line, for a computer without a screen (`plan/61` §3) and for the first trust of an
//! account from before (`plan/61` §10).
//!
//! The running server keeps the list and decides. These commands talk to it with the access file,
//! as an app beside it does, and to Connect for what the person signs in to.
//!
//! In the one case where the account has no trusted device yet, the command line is one itself: it
//! keeps keys of its own in `cli-device.json`, apart from the computer's, and gives them up when a
//! desktop app has taken that place. No agent may use any of this.

use std::io::{BufRead, Write};
use std::net::SocketAddr;
use std::path::Path;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use serde::{Deserialize, Serialize};
use serde::de::DeserializeOwned;
use zerohead_core::rpc::Empty;
use zerohead_core::{
    AccountAttachParams, AccountDetachParams, AccountHostOffer, AccountHostOfferParams,
    AccountLinkCredential, AccountState, AccountStatus, AccountTrustNewListParams,
    TrustEntriesParams, TrustEntriesResult, now_ms,
};
use zerohead_link::account::{
    self as service, AccountError, AppKeys, ApprovalKind, ApprovalState, base64url, from_base64url,
    hex,
};
use zerohead_link::{AccountSession, ConnectConfig};
use zerohead_server::connect_link::{service_url, write_private};
use zerohead_trust::{
    Approval, Body, Entry, HostRecord, Offer, RecoveryKey, Target, TrustList, approval_number,
    commitment, new_recovery_code,
};
use zerohead_tui::TuiError;
use zerohead_tui::client::RpcClient;

use crate::connect::{runtime, sign_in_elsewhere};

const DEVICE_FILE: &str = "cli-device.json";
/// Both sides of an approval ask the service this often (PROTOCOL.md §18.5).
const ASK_EVERY: Duration = Duration::from_secs(2);
/// A request lives ten minutes.
const APPROVAL_LIMIT: Duration = Duration::from_secs(10 * 60);

/// The command line as a device of the account.
#[derive(Serialize, Deserialize)]
struct CommandDevice {
    service: String,
    account_id: String,
    keys: AppKeys,
}

impl CommandDevice {
    fn load(home: &Path) -> Result<Option<Self>> {
        let path = home.join(DEVICE_FILE);
        let bytes = match std::fs::read(&path) {
            Ok(bytes) => bytes,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
            Err(error) => return Err(error).context(format!("could not read {DEVICE_FILE}")),
        };
        // Others must not have been able to read it, or somebody else may be this device too.
        zerohead_runner::platform::private::make_private(&path)
            .context(format!("could not make {DEVICE_FILE} private"))?;
        // Not the error of the reader, which could quote a key.
        let Ok(device) = serde_json::from_slice(&bytes) else {
            bail!("{DEVICE_FILE} cannot be read");
        };
        Ok(Some(device))
    }

    fn save(&self, home: &Path) -> Result<()> {
        write_private(home, DEVICE_FILE, &serde_json::to_value(self)?)
            .context(format!("could not write {DEVICE_FILE}"))
    }

    fn forget(home: &Path) -> Result<()> {
        match std::fs::remove_file(home.join(DEVICE_FILE)) {
            Err(error) if error.kind() != std::io::ErrorKind::NotFound => {
                Err(error).context(format!("could not remove {DEVICE_FILE}"))
            }
            _ => Ok(()),
        }
    }

    /// Whether it may approve others in this list. `None` when it is not in it.
    fn right_in(&self, list: &TrustList) -> Option<bool> {
        Some(list.device(&self.keys.id()?)?.may_approve)
    }

    fn sign(&self, list: &TrustList, body: Body) -> Result<Vec<u8>> {
        let id = self.keys.id().context("the keys cannot be used")?;
        let entry = list.next(id, now_ms() as u64, body);
        self.keys.sign(&entry).context("the keys cannot be used")
    }
}

/// The running zerohead here, signed in to as an app of this computer.
struct Local(RpcClient);

impl Local {
    async fn connect(home: &Path) -> Result<Self> {
        const NOT_RUNNING: &str =
            "zerohead does not run here. Start it first (`zerohead service install`, or `zerohead serve`).";
        let access: serde_json::Value = std::fs::read(home.join(zerohead_server::ACCESS_FILE))
            .ok()
            .and_then(|bytes| serde_json::from_slice(&bytes).ok())
            .context(NOT_RUNNING)?;
        let address: SocketAddr = access["url"]
            .as_str()
            .and_then(|url| url.strip_prefix("http://")?.parse().ok())
            .context(NOT_RUNNING)?;
        let token = access["token"].as_str().context(NOT_RUNNING)?;
        match RpcClient::connect_with_token(address, token).await {
            Ok((client, ..)) => Ok(Self(client)),
            Err(error) => Err(anyhow::anyhow!("{NOT_RUNNING} ({error})")),
        }
    }

    async fn call<R: DeserializeOwned>(&self, method: &str, params: &impl Serialize) -> Result<R> {
        self.0
            .call_slow(method, params)
            .await
            .map_err(|error| match error {
                TuiError::Rpc { error, .. } => anyhow::anyhow!("{}", error.message),
                other => other.into(),
            })
    }

    async fn status(&self) -> Result<AccountStatus> {
        self.call("account.status", &Empty {}).await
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
        Some("list_exists") => "the account got a trusted device meanwhile. Run the command again",
        _ => return anyhow::anyhow!("{error}"),
    };
    anyhow::anyhow!("{words}")
}

fn config(service: &str) -> Result<ConnectConfig> {
    let url = service_url(service).map_err(anyhow::Error::msg)?;
    ConnectConfig::new(url).context("the service address is not usable")
}

/// The whole list as the service has it now, verified, with its entries.
async fn whole_list(
    cfg: &ConnectConfig,
    bearer: &str,
    account_id: &str,
) -> Result<Option<(TrustList, Vec<Vec<u8>>)>> {
    let Some((_, entries)) = service::read_whole_trust(cfg, bearer)
        .await
        .map_err(refused)?
    else {
        return Ok(None);
    };
    let list = TrustList::verify(entries.iter().map(Vec::as_slice))
        .context("the service showed a list that is not true")?;
    let address = cfg.base_url.as_str().trim_end_matches('/');
    if list.account_id() != account_id || list.service() != address {
        bail!("the service showed the list of another account");
    }
    if list.closed().is_some() {
        bail!("this account was deleted");
    }
    Ok(Some((list, entries)))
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
        if status.state == AccountState::Attached {
            println!(
                "This computer is signed in to {}.",
                status.email.as_deref().unwrap_or("an account")
            );
            return Ok(());
        }
        let address = url
            .or(status.service.as_deref())
            .unwrap_or(zerohead_server::DEFAULT_CONNECT_URL);
        let cfg = config(address)?;
        let session = sign_in_elsewhere(&cfg, "To sign in this computer").await?;
        let done = signed_in(home, &local, &status, &cfg, &session).await;
        // The session was only for this. What stays is the computer's own credential.
        crate::connect::sign_out(&cfg, &session).await;
        done
    })
}

async fn signed_in(
    home: &Path,
    local: &Local,
    status: &AccountStatus,
    cfg: &ConnectConfig,
    session: &AccountSession,
) -> Result<()> {
    let me = service::me(cfg, &session.token).await.map_err(refused)?;
    let address = cfg.base_url.as_str().trim_end_matches('/').to_owned();
    let device = CommandDevice::load(home)?
        .filter(|device| device.service == address && device.account_id == me.id);
    let (list, device) = match whole_list(cfg, &session.token, &me.id).await? {
        Some((list, _)) => (list, device),
        None => {
            let linked = status.state == AccountState::None
                && status.service.as_deref() == Some(&address)
                && status.account_id.as_deref() == Some(&me.id);
            if !linked {
                bail!(
                    "{} has no trusted device yet. Sign in to the zerohead app on your phone or your computer first. Then run this again.",
                    me.email
                );
            }
            let device = first_trust(home, local, cfg, session, &me, device).await?;
            let (list, _) = whole_list(cfg, device.keys.credential(), &me.id)
                .await?
                .context("the service does not show the new list")?;
            (list, Some(device))
        }
    };
    accept(local, status, &me.id, &list).await?;

    let offer: AccountHostOffer = local
        .call(
            "account.host_offer",
            &AccountHostOfferParams {
                service: address.clone(),
            },
        )
        .await?;
    // A computer that the service knows with this key goes on as the same one.
    let known = status.service.as_deref() == Some(&address)
        && status.account_id.as_deref() == Some(&me.id)
        && status.host_key.as_ref() == Some(&offer.host_key);
    let host_key = from_base64url(&offer.host_key).context("the offer cannot be read")?;
    let trusted = device
        .as_ref()
        .filter(|device| device.right_in(&list) == Some(true));
    let (computer_id, credential, reserved) = if known {
        let link: AccountLinkCredential = local.call("account.link_credential", &Empty {}).await?;
        (link.computer_id.clone(), link.credential.clone(), false)
    } else {
        // Only the device that made the reservation may sign for it.
        let bearer = trusted.map_or(session.token.as_str(), |device| device.keys.credential());
        let computer =
            service::reserve_computer(cfg, bearer, &offer.name, &host_key, &offer.server_id)
                .await
                .map_err(refused)?;
        (
            computer.computer_id.clone(),
            computer.credential.clone(),
            true,
        )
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
    let joined = match trusted {
        Some(device) => add_own_computer(cfg, device, &me.id, host).await,
        None => be_approved(cfg, &credential, &me.id, &list, host).await,
    };
    let entries = match joined {
        Ok(entries) => entries,
        Err(error) => {
            if reserved {
                let _ = service::discard_computer(cfg, &credential).await;
            }
            return Err(error);
        }
    };
    let _: AccountStatus = local
        .call(
            "account.attach",
            &AccountAttachParams {
                service: address,
                account_id: me.id,
                email: me.email.clone(),
                computer_id,
                credential,
                entries: entries.iter().map(|entry| base64url(entry)).collect(),
            },
        )
        .await?;
    println!("This computer is signed in to {}.", me.email);
    if trusted.is_some() {
        println!("Now sign in on your phone. When it asks to be approved, run here:");
        println!("  zerohead devices approve --may-approve");
    }
    Ok(())
}

/// A computer that was used with another account or list asks before it changes sides.
async fn accept(
    local: &Local,
    status: &AccountStatus,
    account_id: &str,
    list: &TrustList,
) -> Result<()> {
    let list_id = hex(&list.id());
    let Some(before) = &status.belongs_to else {
        return Ok(());
    };
    if before.account_id == account_id
        && before.list_id.as_ref().is_none_or(|before| *before == list_id)
    {
        return Ok(());
    }
    println!(
        "{}",
        if before.account_id == account_id {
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
    let accepted = AccountTrustNewListParams {
        account_id: account_id.to_owned(),
        list_id,
    };
    let _: AccountStatus = local.call("account.trust_new_list", &accepted).await?;
    Ok(())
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
    println!("{} has no trusted device yet. This computer becomes the first one.", me.email);
    if !me.email_confirmed
        && service::send_email_code(cfg, &session.token)
            .await
            .map_err(refused)?
    {
        println!("We sent six digits to {}.", me.email);
        let code = ask("The digits:")?;
        service::confirm_email(cfg, &session.token, &code)
            .await
            .map_err(refused)?;
    }
    let link: AccountLinkCredential = local.call("account.link_credential", &Empty {}).await?;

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
    let recovery = RecoveryKey::from_code(&code, &me.id).context("the code cannot be used")?;

    let device = match device {
        Some(device) => device,
        None => {
            let device = CommandDevice {
                service: cfg.base_url.as_str().trim_end_matches('/').to_owned(),
                account_id: me.id.clone(),
                keys: AppKeys::generate(),
            };
            // Before the service has it: a list whose only keys are lost helps nobody.
            device.save(home)?;
            device
        }
    };
    let mut name = zerohead_runner::platform::computer_name();
    while name.len() > 100 {
        name.pop();
    }
    let record = device
        .keys
        .record(&format!("{name} (commands)"), std::env::consts::OS)
        .context("the keys cannot be used")?;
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
    let start = device.keys.sign(&start).context("the keys cannot be used")?;
    service::start_trust(
        cfg,
        &session.token,
        &start,
        &device.keys.credential_hash(),
        Some(&link.credential),
    )
    .await
    .map_err(refused)?;
    Ok(device)
}

/// The command line may approve, so it signs for this computer itself.
async fn add_own_computer(
    cfg: &ConnectConfig,
    device: &CommandDevice,
    account_id: &str,
    mut host: HostRecord,
) -> Result<Vec<Vec<u8>>> {
    let credential = device.keys.credential();
    let (list, _) = whole_list(cfg, credential, account_id)
        .await?
        .context("the account has no list")?;
    host.epoch = epoch_for(&list, &host)?;
    let entry = device.sign(&list, Body::Host(host))?;
    service::add_trust_entries(cfg, credential, &[entry])
        .await
        .map_err(refused)?;
    let (_, entries) = whole_list(cfg, credential, account_id)
        .await?
        .context("the account has no list")?;
    Ok(entries)
}

/// The epoch the list asks for, or the one that was offered to a list that does not know the
/// server.
fn epoch_for(list: &TrustList, host: &HostRecord) -> Result<u32> {
    let next = list
        .next_epoch(&host.server_id)
        .context("this computer cannot be added any more")?;
    Ok(if next == 1 { host.epoch } else { next })
}

/// Asks a trusted device to let this computer in (PROTOCOL.md §17.5, as N).
async fn be_approved(
    cfg: &ConnectConfig,
    credential: &str,
    account_id: &str,
    list: &TrustList,
    host: HostRecord,
) -> Result<Vec<Vec<u8>>> {
    let (computer_id, host_key) = (host.computer_id.clone(), host.host_key);
    let (name, platform) = (host.name.clone(), host.platform.clone());
    let offer = Offer {
        device: None,
        host: Some(host),
    }
    .encode();
    let mut random = [0u8; 32];
    getrandom::fill(&mut random)?;
    let asked = service::ask_approval(
        cfg,
        credential,
        &commitment(&offer, &random),
        ApprovalKind::Host,
        &name,
        &platform,
    )
    .await
    .map_err(refused)?;
    let ticket = asked.ticket();
    println!("Now open zerohead on a device that is in your account, and approve this computer.");
    let approved = async {
        let approval = wait_for(cfg, ticket, |mine| mine.approval).await?;
        service::reveal_approval(cfg, ticket, &offer, &random, None)
            .await
            .map_err(refused)?;
        // As the list says it. What the service calls the other device is only a claim.
        let approver = list
            .device(&approval.approver)
            .map(|device| device.record.name.clone());
        println!(
            "{} shows a number.",
            approver.as_deref().unwrap_or("The other device")
        );
        let number = spaced(&approval_number(&offer, &random, &approval));
        if !yes(&format!("Is it {number}? Do they match?"))? {
            bail!("the numbers have to match. Nothing changed");
        }
        service::confirm_approval(cfg, ticket)
            .await
            .map_err(refused)?;
        println!("Now press the same on the other device.");
        wait_for(cfg, ticket, |mine| {
            (mine.state == ApprovalState::Approved).then_some(())
        })
        .await?;
        let (list, entries) = whole_list(cfg, credential, account_id)
            .await?
            .context("the account has no list")?;
        check_approved(&list, &approval, &computer_id, &host_key)?;
        Ok(entries)
    }
    .await;
    if approved.is_err() {
        let _ = service::cancel_approval(cfg, ticket).await;
    }
    approved
}

/// Step 6 of PROTOCOL.md §17.5: the list is the one the two numbers were made from.
fn check_approved(
    list: &TrustList,
    approval: &Approval,
    computer_id: &str,
    host_key: &[u8],
) -> Result<()> {
    let ours = list
        .host(computer_id)
        .is_some_and(|host| host.record.host_key[..] == *host_key);
    let approver = list
        .device(&approval.approver)
        .is_some_and(|device| device.may_approve);
    if list.id() != approval.list_id || !list.knows(&approval.head) || !approver || !ours {
        bail!("the service showed another list than the device that approved. Nothing changed");
    }
    Ok(())
}

/// Asks about the own request until it says what is waited for.
async fn wait_for<T>(
    cfg: &ConnectConfig,
    ticket: &str,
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
        let Some(list) = local.list().await? else {
            println!("This computer is not signed in to an account. `zerohead sign-in` does that.");
            return Ok(());
        };
        println!("{}", status.email.as_deref().unwrap_or("Your account"));
        match status.state {
            AccountState::Removed => println!("This computer was removed from the account."),
            AccountState::Closed => println!("This account was deleted."),
            AccountState::NewList => println!(
                "The account has a new list of devices. If you started it again, run `zerohead sign-in`."
            ),
            AccountState::Attached | AccountState::None => {}
        }
        print_devices(&list, status.computer_id.as_deref());
        Ok(())
    })
}

/// A name out of a list, without what could move the cursor or hide the rest of the line.
fn plain(name: &str) -> String {
    name.escape_debug().to_string()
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

/// Lets a device in (PROTOCOL.md §17.5, as T), as long as the command line is a trusted device.
pub fn approve(home: &Path, may_approve: bool) -> Result<()> {
    no_agents()?;
    runtime()?.block_on(async {
        let Some(device) = CommandDevice::load(home)? else {
            bail!("approve new devices on your phone, or in the zerohead app on your computer");
        };
        let cfg = config(&device.service)?;
        let credential = device.keys.credential();
        let (list, _) = whole_list(&cfg, credential, &device.account_id)
            .await?
            .context("the account has no list")?;
        if device.right_in(&list) != Some(true) {
            bail!("approve new devices on your phone, or in the zerohead app on your computer");
        }

        println!("Waiting for a device that asks to be approved. Sign in on it now.");
        let asked = wait_for_request(&cfg, credential, |asked| Some(asked.clone())).await?;
        let promised = asked
            .commitment()
            .context("the request cannot be read")?;
        println!("{} ({}) wants to join.", plain(&asked.name), plain(&asked.platform));
        if !yes("Did you just start that?")? {
            service::refuse_approval(&cfg, credential, &asked.id)
                .await
                .map_err(refused)?;
            bail!("refused. If it was not you, someone may know your password");
        }
        let let_in = let_in(&cfg, &device, list, &asked.id, &promised, may_approve).await;
        if let_in.is_err() {
            let _ = service::refuse_approval(&cfg, credential, &asked.id).await;
        }
        let platform = let_in?;

        let (list, _) = whole_list(&cfg, credential, &device.account_id)
            .await?
            .context("the account has no list")?;
        let desktop = matches!(platform.as_deref(), Some("windows" | "macos" | "linux"));
        if desktop && list.trusted() > 1 {
            // The desktop app is here now. This is what the command line held the place for.
            leave(&cfg, &device, None).await?;
            CommandDevice::forget(home)?;
            println!("The commands on this computer cannot approve devices any more. Your app does it now.");
        }
        Ok(())
    })
}

/// Waits until the account's one request says what is waited for.
async fn wait_for_request<T>(
    cfg: &ConnectConfig,
    credential: &str,
    ready: impl Fn(&service::WaitingApproval) -> Option<T>,
) -> Result<T> {
    let deadline = tokio::time::Instant::now() + APPROVAL_LIMIT;
    while tokio::time::Instant::now() < deadline {
        match service::waiting_approval(cfg, credential).await {
            Ok(Some(asked)) => {
                if let Some(ready) = ready(&asked) {
                    return Ok(ready);
                }
            }
            Ok(None) | Err(AccountError::Unreachable) => {}
            Err(error) => return Err(refused(error)),
        }
        tokio::time::sleep(ASK_EVERY).await;
    }
    bail!("nothing happened for ten minutes. Run the command again")
}

/// The platform of the device that came in, when there was one.
async fn let_in(
    cfg: &ConnectConfig,
    device: &CommandDevice,
    list: TrustList,
    id: &str,
    promised: &[u8; 32],
    may_approve: bool,
) -> Result<Option<String>> {
    let credential = device.keys.credential();
    let mut random = [0u8; 32];
    getrandom::fill(&mut random)?;
    let approval = Approval {
        random,
        list_id: list.id(),
        head: list.head(),
        approver: device.keys.id().context("the keys cannot be used")?,
    };
    service::open_approval(cfg, credential, id, &random, &approval.list_id, &approval.head)
        .await
        .map_err(refused)?;
    let still = |asked: &service::WaitingApproval| asked.id == id;
    let (offer, theirs) = wait_for_request(cfg, credential, |asked| {
        asked.revealed().filter(|_| still(asked))
    })
    .await?;
    if commitment(&offer, &theirs) != *promised {
        bail!("the new device changed its keys on the way. Somebody may sit in between. Refused");
    }
    let number = spaced(&approval_number(&offer, &theirs, &approval));
    let offer = Offer::parse(&offer).context("the request cannot be read")?;
    let asks = match (&offer.device, &offer.host) {
        (Some(new), Some(_)) => format!("{}, which also runs agents,", plain(&new.name)),
        (Some(new), None) => plain(&new.name),
        (None, Some(host)) => format!("{}, a computer that runs agents,", plain(&host.name)),
        (None, None) => bail!("the request cannot be read"),
    };
    println!("{asks} shows a number.");
    if !yes(&format!("Is it {number}? Do they match?"))? {
        bail!("the numbers have to match. Refused");
    }
    println!("Now press the same on the new device.");
    wait_for_request(cfg, credential, |asked| {
        (still(asked) && asked.state == ApprovalState::Confirmed).then_some(())
    })
    .await?;

    // Once more when an entry came in between.
    for _ in 0..3 {
        let (mut list, _) = whole_list(cfg, credential, &device.account_id)
            .await?
            .context("the account has no list")?;
        if list.id() != approval.list_id {
            bail!("the account was started again meanwhile");
        }
        let mut entries = Vec::new();
        if let Some(new) = &offer.device
            && list.device(&new.id()).is_none()
        {
            let body = Body::Device {
                device: new.clone(),
                may_approve,
                replaces: None,
            };
            let entry = device.sign(&list, body)?;
            list.add(&entry)?;
            entries.push(entry);
        }
        if let Some(host) = &offer.host {
            let epoch = epoch_for(&list, host)?;
            let host = HostRecord {
                epoch,
                ..host.clone()
            };
            entries.push(device.sign(&list, Body::Host(host))?);
        }
        match service::approve(cfg, credential, id, &entries).await {
            Ok(_) => {
                println!("It is in.");
                return Ok(offer.device.map(|new| new.platform));
            }
            Err(error) if error.code() == Some("list_moved") => {}
            Err(error) => return Err(refused(error)),
        }
    }
    bail!("the account changes all the time. Run the command again")
}

// `zerohead sign-out`

/// Takes the command line's own device out of the list and, before it, a computer. Tries again
/// when an entry came in between.
async fn leave(
    cfg: &ConnectConfig,
    device: &CommandDevice,
    computer: Option<(&str, bool)>,
) -> Result<bool> {
    let credential = device.keys.credential();
    let id = device.keys.id().context("the keys cannot be used")?;
    for _ in 0..3 {
        let (mut list, _) = whole_list(cfg, credential, &device.account_id)
            .await?
            .context("the account has no list")?;
        let mut entries = Vec::new();
        if let Some((computer_id, stop_agents)) = computer
            && list.host(computer_id).is_some()
        {
            let target = Target::Host {
                computer_id: computer_id.to_owned(),
                stop_agents,
            };
            let entry = device.sign(&list, Body::Remove(target))?;
            list.add(&entry)?;
            entries.push(entry);
        }
        // The last one that may approve has to stay in the list.
        let last = list.trusted() == 1 && device.right_in(&list) == Some(true);
        if !last {
            entries.push(device.sign(&list, Body::Remove(Target::Device(id)))?);
        }
        if entries.is_empty() {
            return Ok(!last);
        }
        match service::add_trust_entries(cfg, credential, &entries).await {
            Ok(_) => return Ok(!last),
            Err(error) if error.code() == Some("list_moved") => {}
            Err(error) => return Err(refused(error)),
        }
    }
    bail!("the account changes all the time")
}

pub fn sign_out(home: &Path, stop_agents: Option<bool>) -> Result<()> {
    no_agents()?;
    runtime()?.block_on(async {
        let local = Local::connect(home).await?;
        let status = local.status().await?;
        let Some(computer_id) = status.computer_id else {
            println!("This computer is not signed in to an account.");
            return Ok(());
        };
        let list = local.list().await?;
        let device = CommandDevice::load(home)?.filter(|device| {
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
        let removed = match &device {
            Some(device) => {
                let cfg = config(&device.service)?;
                match leave(&cfg, device, Some((&computer_id, stop_agents))).await {
                    Ok(gone) => {
                        if gone {
                            CommandDevice::forget(home)?;
                        }
                        true
                    }
                    Err(error) => {
                        println!("The list of your devices could not be changed: {error}.");
                        false
                    }
                }
            }
            None => list.is_none(),
        };
        let _: AccountStatus = local
            .call("account.detach", &AccountDetachParams { stop_agents })
            .await?;
        println!("This computer is signed out. Its companies and files are still here.");
        println!(
            "{}",
            if stop_agents {
                "Its agents are on hold."
            } else {
                "Its agents go on working."
            }
        );
        if !removed {
            println!(
                "It is still in the list of your devices. Remove it on your phone, under Account and devices."
            );
        }
        Ok(())
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_name_from_a_list_cannot_write_over_the_terminal() {
        assert_eq!(plain("Pixel \u{202e}evil"), "Pixel \\u{202e}evil");
        assert_eq!(plain("Zoë’s PC"), "Zoë’s PC");
        assert_eq!(spaced("012345"), "012 345");
    }

    #[test]
    fn the_device_of_the_commands_is_kept_for_this_user_alone() {
        let home = tempfile::tempdir().unwrap();
        assert!(CommandDevice::load(home.path()).unwrap().is_none());
        let device = CommandDevice {
            service: "https://connect.example".into(),
            account_id: "u".into(),
            keys: AppKeys::generate(),
        };
        device.save(home.path()).unwrap();
        let read = CommandDevice::load(home.path()).unwrap().unwrap();
        assert_eq!(read.keys.id(), device.keys.id());
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = |file: &std::path::Path| file.metadata().unwrap().permissions().mode();
            assert_eq!(mode(&home.path().join(DEVICE_FILE)) & 0o777, 0o600);
        }
        CommandDevice::forget(home.path()).unwrap();
        CommandDevice::forget(home.path()).unwrap();
        assert!(CommandDevice::load(home.path()).unwrap().is_none());
    }
}
