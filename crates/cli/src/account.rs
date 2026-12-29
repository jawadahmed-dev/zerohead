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
use std::path::Path;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use zerohead_client::{ClientError, RpcClient, auth};
use zerohead_core::rpc::Empty;
use zerohead_core::{
    AccountAttachParams, AccountBranch, AccountChooseBranchParams, AccountDetachParams,
    AccountHostOffer, AccountHostOfferParams, AccountLinkCredential, AccountState, AccountStatus,
    AccountTrustNewListParams, TrustEntriesParams, TrustEntriesResult, now_ms,
};
use zerohead_link::account::{
    self as service, AccountError, AppKeys, ApprovalKind, ApprovalState, CheckFor, base64url,
    from_base64url, hex,
};
use zerohead_link::{AccountSession, ConnectConfig};
use zerohead_server::connect_link::{service_url, write_private};
use zerohead_trust::{
    Approval, Body, Entry, HostRecord, Offer, RecoveryKey, Target, TrustList, approval_number,
    commitment, new_recovery_code,
};

use crate::connect::{runtime, sign_in_elsewhere};

const DEVICE_FILE: &str = "cli-device.json";
/// Both sides of an approval ask the service this often (PROTOCOL.md §18.5).
const ASK_EVERY: Duration = Duration::from_secs(2);
/// A request lives ten minutes.
const APPROVAL_LIMIT: Duration = Duration::from_secs(10 * 60);
/// At the end of an entry (PROTOCOL.md §17.2).
const SIGNATURE_BYTES: usize = 64;
const MOVES: &str = "the list of your devices changes all the time. Run the command again";
const ALARM: &str = "Do not try again right away. Different numbers can mean that someone is between your devices. Nothing changed";

/// Entries that were signed, until it is known what became of them. One that was signed can still
/// be published by whoever saw it, so the same bytes are sent again and nothing else is signed for
/// their place (PROTOCOL.md §17.3).
#[derive(Serialize, Deserialize)]
struct Signed {
    what: Change,
    /// base64url.
    entries: Vec<String>,
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
enum Change {
    Entries,
    /// The answer to this request.
    Approve(String),
}

/// The command line as a device of the account.
#[derive(Serialize, Deserialize)]
struct CommandDevice {
    service: String,
    account_id: String,
    keys: AppKeys,
    /// The first entry of the list, once it is signed.
    #[serde(default)]
    start: Option<String>,
    #[serde(default)]
    signed: Option<Signed>,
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

    /// The account's list as the service has it now, verified.
    async fn list(&self, cfg: &ConnectConfig) -> Result<(TrustList, Vec<Vec<u8>>)> {
        whole_list(cfg, self.keys.credential(), &self.account_id)
            .await?
            .context("the account has no list")
    }

    /// Lets go of these keys when the list says that they were taken out of the account. This
    /// device began the list, so it was in it. What the service alone says is not enough.
    fn forget_if_removed(&self, home: &Path, list: &TrustList) -> Result<bool> {
        let start = self.start.as_deref().and_then(from_base64url);
        let began = start.and_then(|start| Some(Entry::parse(&start).ok()?.hash));
        let removed = began == Some(list.id()) && self.right_in(list).is_none();
        if removed {
            Self::forget(home)?;
        }
        Ok(removed)
    }

    /// Finds out what became of entries that were sent without an answer. `false` when the service
    /// says that this device is not in the account any more, which such an entry may have done.
    async fn settle(&mut self, home: &Path, cfg: &ConnectConfig) -> Result<bool> {
        let Some(signed) = &self.signed else {
            return Ok(true);
        };
        let entries: Vec<Vec<u8>> = signed
            .entries
            .iter()
            .map(|entry| from_base64url(entry))
            .collect::<Option<_>>()
            .context("the saved entries cannot be read")?;
        let first = Entry::parse(entries.first().context("the saved entries are gone")?)?;
        let whole = match service::read_whole_trust(cfg, self.keys.credential()).await {
            Ok(whole) => whole,
            Err(AccountError::DeviceRemoved) => return Ok(false),
            Err(error) => return Err(refused(error)),
        };
        let (_, list) = whole.context("the account has no list")?;
        let list = TrustList::verify(list.iter().map(Vec::as_slice))
            .context("the service showed a list that is not true")?;
        // Theirs or another entry has the place, so nothing can come of it any more.
        if !list.knows(&first.hash) && list.len() <= first.entry.number as usize {
            // Refused or taken, either way it is known now.
            let _ = send(cfg, self.keys.credential(), &signed.what, &entries).await?;
        }
        self.signed = None;
        self.save(home)?;
        Ok(true)
    }

    /// Signs what comes next in `list` and publishes it: first it goes into a copy of the list,
    /// then the service is asked about it without the signatures, and only then it is saved and
    /// sent. `false` when the list moved meanwhile, and nothing came of it.
    async fn publish(
        &mut self,
        home: &Path,
        cfg: &ConnectConfig,
        what: Change,
        list: &TrustList,
        bodies: Vec<Body>,
    ) -> Result<bool> {
        let id = self.keys.id().context("the keys cannot be used")?;
        let mut list = list.clone();
        let mut entries = Vec::new();
        for body in bodies {
            let entry = list.next(id, now_ms() as u64, body);
            let entry = self.keys.sign(&entry).context("the keys cannot be used")?;
            list.add(&entry)?;
            entries.push(entry);
        }
        let payloads: Vec<Vec<u8>> = entries
            .iter()
            .map(|entry| entry[..entry.len() - SIGNATURE_BYTES].to_vec())
            .collect();
        let check = match &what {
            Change::Entries => CheckFor::Entries,
            Change::Approve(id) => CheckFor::Approve(id),
        };
        match service::check_trust(cfg, self.keys.credential(), check, &payloads).await {
            Ok(()) => {}
            Err(error) if error.code() == Some("list_moved") => return Ok(false),
            Err(error) => return Err(refused(error)),
        }
        self.signed = Some(Signed {
            what: what.clone(),
            entries: entries.iter().map(|entry| base64url(entry)).collect(),
        });
        self.save(home)?;
        let published = send(cfg, self.keys.credential(), &what, &entries).await?;
        self.signed = None;
        self.save(home)?;
        match published {
            Ok(()) => Ok(true),
            Err(error) if error.code() == Some("list_moved") => Ok(false),
            Err(error) => Err(refused(error)),
        }
    }
}

/// Sends signed entries until the service says what became of them. An error outside means that
/// nobody knows, so they have to be sent again.
async fn send(
    cfg: &ConnectConfig,
    credential: &str,
    what: &Change,
    entries: &[Vec<u8>],
) -> Result<std::result::Result<(), AccountError>> {
    for _ in 0..3 {
        let sent = match what {
            Change::Entries => service::add_trust_entries(cfg, credential, entries).await,
            Change::Approve(id) => service::approve(cfg, credential, id, entries).await,
        };
        match sent {
            Ok(_) => return Ok(Ok(())),
            Err(AccountError::Unreachable | AccountError::InvalidAnswer) => {
                tokio::time::sleep(ASK_EVERY).await;
            }
            Err(error) => return Ok(Err(error)),
        }
    }
    bail!("Connect did not answer, so it is not known whether this happened. Run the command again")
}

/// The running zerohead here, signed in to as an app of this computer.
struct Local(RpcClient);

impl Local {
    async fn connect(home: &Path) -> Result<Self> {
        const NOT_RUNNING: &str = "zerohead does not run here. Start it first (`zerohead service install`, or `zerohead serve`).";
        let access = auth::load_access(home).context(NOT_RUNNING)?;
        let address = access.address().context(NOT_RUNNING)?;
        match RpcClient::connect_with_token(address, &access.token).await {
            Ok((client, ..)) => Ok(Self(client)),
            Err(error) => Err(anyhow::anyhow!("{NOT_RUNNING} ({error})")),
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
    if let AccountError::Refused { details, .. } = &error {
        let words = match details["reason"].as_str() {
            Some("computer_did_not_agree") => {
                "the computer did not say that this app is on it. Start again in the app on that computer"
            }
            Some("list_full") => {
                "the list of this account's devices is full. Devices can still be removed, but none can be added"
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
        if status.state == AccountState::Branch {
            bail!("there are two versions of the list of your devices. Run `zerohead devices choose` first");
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
    let mut device = CommandDevice::load(home)?
        .filter(|device| device.service == address && device.account_id == me.id);
    if let Some(known) = &mut device {
        // What it can do is up to the list below, and its keys stay either way.
        known.settle(home, cfg).await?;
    }
    let (list, mut device) = match whole_list(cfg, &session.token, &me.id).await? {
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

    let mut offer = host_offer(local, &address).await?;
    let in_list = |offer: &AccountHostOffer| {
        let key = from_base64url(&offer.host_key);
        let mut hosts = list.hosts().iter();
        hosts
            .find(|host| key.as_deref() == Some(&host.record.host_key[..]))
            .map(|host| host.record.computer_id.clone())
    };
    let let_in = in_list(&offer);
    if let_in.is_some() && let_in == status.computer_id {
        // It was approved, and only the last step did not happen.
        let link: AccountLinkCredential = local.call("account.link_credential", &Empty {}).await?;
        let (_, entries) = whole_list(cfg, &link.credential, &me.id)
            .await?
            .context("the account has no list")?;
        let link = (link.computer_id.clone(), link.credential.clone());
        return attach(local, address, &me, link, &entries).await;
    }
    if let_in.is_some() {
        // Approved as a computer whose sign-in is lost. The server lets go of that key when it is
        // asked to take part without it.
        let _ = attach(
            local,
            address.clone(),
            &me,
            ("lost".into(), "lost".into()),
            &whole_list(cfg, &session.token, &me.id)
                .await?
                .context("the account has no list")?
                .1,
        )
        .await;
        offer = host_offer(local, &address).await?;
    }
    // A computer that the service knows with this key goes on as the same one.
    let known = status.service.as_deref() == Some(&address)
        && status.account_id.as_deref() == Some(&me.id)
        && status.host_key.as_ref() == Some(&offer.host_key);
    let host_key = from_base64url(&offer.host_key).context("the offer cannot be read")?;
    let mut trusted = device
        .as_mut()
        .filter(|device| device.right_in(&list) == Some(true));
    let (computer_id, credential, reserved) = if known {
        let link: AccountLinkCredential = local.call("account.link_credential", &Empty {}).await?;
        (link.computer_id.clone(), link.credential.clone(), false)
    } else {
        // Only the device that made the reservation may sign for it.
        let bearer = trusted
            .as_ref()
            .map_or(session.token.as_str(), |device| device.keys.credential());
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
    let joined = match &mut trusted {
        Some(device) => add_own_computer(home, cfg, device, host).await,
        None => be_approved(cfg, &credential, &me.id, host).await,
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
    let approves = trusted.is_some();
    attach(local, address, &me, (computer_id, credential), &entries).await?;
    if approves {
        println!("Now sign in on your phone. When it asks to be approved, run here:");
        println!("  zerohead devices approve --may-approve");
    }
    Ok(())
}

async fn host_offer(local: &Local, service: &str) -> Result<AccountHostOffer> {
    let ask = AccountHostOfferParams {
        service: service.to_owned(),
        // The commands are no app that joins the computer.
        app: None,
    };
    local.call("account.host_offer", &ask).await
}

/// `computer` is the ID and the credential.
async fn attach(
    local: &Local,
    service: String,
    me: &service::Me,
    computer: (String, String),
    entries: &[Vec<u8>],
) -> Result<()> {
    let params = AccountAttachParams {
        service,
        account_id: me.id.clone(),
        email: me.email.clone(),
        computer_id: computer.0,
        credential: computer.1,
        entries: entries.iter().map(|entry| base64url(entry)).collect(),
    };
    let _: AccountStatus = local.call("account.attach", &params).await?;
    println!("This computer is signed in to {}.", me.email);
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
    let same = before.account_id == account_id
        && before
            .list_id
            .as_ref()
            .is_none_or(|before| *before == list_id);
    let newest = before.head.as_deref().and_then(service::hash_from_hex);
    let goes_on = newest.is_none_or(|head| list.knows(&head));
    if same && goes_on {
        return Ok(());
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
    println!(
        "{} has no trusted device yet. This computer becomes the first one.",
        me.email
    );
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
    let device = match device {
        Some(device) if device.start.is_some() => device,
        device => sign_start(home, cfg, me, device)?,
    };
    let start = device
        .start
        .as_deref()
        .and_then(from_base64url)
        .context("the saved entry cannot be read")?;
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
            if error.code() == Some("entry_refused") {
                let device = CommandDevice {
                    start: None,
                    ..device
                };
                device.save(home)?;
            }
            Err(refused(error))
        }
    }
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

    let mut device = device.unwrap_or_else(|| CommandDevice {
        service: cfg.base_url.as_str().trim_end_matches('/').to_owned(),
        account_id: me.id.clone(),
        keys: AppKeys::generate(),
        start: None,
        signed: None,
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
    device.start = Some(base64url(&start));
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
        let (list, _) = device.list(cfg).await?;
        let host = HostRecord {
            epoch: epoch_for(&list, &host)?,
            ..host.clone()
        };
        let bodies = vec![Body::Host(host)];
        if device
            .publish(home, cfg, Change::Entries, &list, bodies)
            .await?
        {
            return Ok(device.list(cfg).await?.1);
        }
    }
    bail!("{MOVES}")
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

/// Asks a trusted device to let this computer in (PROTOCOL.md §17.5, as N).
async fn be_approved(
    cfg: &ConnectConfig,
    credential: &str,
    account_id: &str,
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
        // What came first counts. The number is made from it and from nothing that comes later.
        let approval = wait_for(cfg, ticket, None, |mine| mine.approval).await?;
        let (list, entries) = whole_list(cfg, credential, account_id)
            .await?
            .context("the account has no list")?;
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
        let (list, entries) = whole_list(cfg, credential, account_id)
            .await?
            .context("the account has no list")?;
        check_approved(&list, &entries, &approval, &computer_id, &host_key)?;
        Ok(entries)
    }
    .await;
    if approved.is_err() {
        let _ = service::cancel_approval(cfg, ticket).await;
    }
    approved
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
    computer_id: &str,
    host_key: &[u8],
) -> Result<()> {
    let added_by = entries.iter().find_map(|entry| {
        let entry = Entry::parse(entry).ok()?.entry;
        matches!(&entry.body, Body::Host(host)
            if host.computer_id == computer_id && host.host_key[..] == *host_key)
        .then_some(entry.signer)
    });
    if list.id() != approval.list_id
        || !list.knows(&approval.head)
        || list.host(computer_id).is_none()
        || added_by != Some(approval.approver)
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
            AccountState::Branch => println!(
                "There are two versions of the list of your devices. Only devices in both can connect until you run `zerohead devices choose`."
            ),
            AccountState::Attached | AccountState::None => {}
        }
        print_devices(&list, status.computer_id.as_deref());
        if let Some(device) = CommandDevice::load(home)?
            && !device.forget_if_removed(home, &list)?
            && let Err(error) = make_way(home, device).await
        {
            // It is tried again the next time.
            println!("Connect could not be asked about your devices: {error}.");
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

/// Lets a device in (PROTOCOL.md §17.5, as T), as long as the command line is a trusted device.
pub fn approve(home: &Path, may_approve: bool) -> Result<()> {
    const ELSEWHERE: &str =
        "approve new devices on your phone, or in the zerohead app on your computer";
    no_agents()?;
    runtime()?.block_on(async {
        let Some(mut device) = CommandDevice::load(home)? else {
            bail!("{ELSEWHERE}");
        };
        let cfg = config(&device.service)?;
        if !device.settle(home, &cfg).await? {
            bail!("{ELSEWHERE}");
        }
        let credential = device.keys.credential().to_owned();
        let (list, _) = device.list(&cfg).await?;
        if device.right_in(&list) != Some(true) {
            bail!("{ELSEWHERE}");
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
        if let_in.is_err() && device.signed.is_none() {
            let _ = service::refuse_approval(&cfg, &credential, &asked.id).await;
        }
        let_in?;
        make_way(home, device).await
    })
}

/// The command line holds the place of a trusted device only until a desktop app is there. Then it
/// takes itself out of the list, as long as somebody else may approve.
async fn make_way(home: &Path, mut device: CommandDevice) -> Result<()> {
    let cfg = config(&device.service)?;
    if !device.settle(home, &cfg).await? {
        // The list of the zerohead here has to say so too (`forget_if_removed`).
        return Ok(());
    }
    let (list, _) = device.list(&cfg).await?;
    let own = device.keys.id();
    let mut others = list
        .devices()
        .iter()
        .filter(|other| Some(other.record.id()) != own);
    let desktop = others
        .clone()
        .any(|other| matches!(&*other.record.platform, "windows" | "macos" | "linux"));
    if desktop
        && others.any(|other| other.may_approve)
        && leave(home, &cfg, &mut device, None).await?
    {
        CommandDevice::forget(home)?;
        println!(
            "The commands on this computer cannot approve devices any more. Your app does it now."
        );
    }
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

async fn let_in(
    home: &Path,
    cfg: &ConnectConfig,
    device: &mut CommandDevice,
    list: TrustList,
    id: &str,
    promised: &[u8; 32],
    may_approve: bool,
) -> Result<()> {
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
    }
    if let Some(host) = &offer.host {
        let known = list.host_of_server(&host.server_id);
        if known.is_some_and(|known| known.record.computer_id == host.computer_id) {
            println!(
                "It is the app of {}, which is in your account already.",
                plain(&host.name)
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
        let (list, _) = device.list(cfg).await?;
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
        if device.publish(home, cfg, what, &list, bodies).await? {
            println!("It is in.");
            return Ok(());
        }
    }
    bail!("{MOVES}")
}

// `zerohead sign-out`

/// Takes the command line's own device out of the list and, before it, a computer. Tries again
/// when an entry came in between.
async fn leave(
    home: &Path,
    cfg: &ConnectConfig,
    device: &mut CommandDevice,
    computer: Option<(&str, bool)>,
) -> Result<bool> {
    let id = device.keys.id().context("the keys cannot be used")?;
    if !device.settle(home, cfg).await? {
        bail!("Connect says that the commands on this computer were removed from the account");
    }
    for _ in 0..3 {
        let (list, _) = device.list(cfg).await?;
        let mut bodies = Vec::new();
        if let Some((computer_id, stop_agents)) = computer
            && list.host(computer_id).is_some()
        {
            bodies.push(Body::Remove(Target::Host {
                computer_id: computer_id.to_owned(),
                stop_agents,
            }));
        }
        // The last one that may approve has to stay in the list.
        let last = list.trusted() == 1 && device.right_in(&list) == Some(true);
        if !last {
            bodies.push(Body::Remove(Target::Device(id)));
        }
        if bodies.is_empty()
            || device
                .publish(home, cfg, Change::Entries, &list, bodies)
                .await?
        {
            return Ok(!last);
        }
    }
    bail!("{MOVES}")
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
        let device = CommandDevice::load(home)?;
        if let (Some(list), Some(device)) = (&list, &device) {
            device.forget_if_removed(home, list)?;
        }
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
        let removed = match &mut device {
            Some(device) => {
                let cfg = config(&device.service)?;
                match leave(home, &cfg, device, Some((&computer_id, stop_agents))).await {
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
    fn a_name_and_a_number_are_shown_plainly() {
        assert_eq!(plain("\u{200b} "), "A device without a name");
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
            start: None,
            signed: None,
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
