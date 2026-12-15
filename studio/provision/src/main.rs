// The Android UI owns prompts and encrypted storage. No credentials in argv, logs or files.
use base64::{Engine, engine::general_purpose::STANDARD};
use isideload::{
    anisette::remote_v3::RemoteV3AnisetteProvider,
    auth::apple_account::{
        AppleAccount, TwoFactorCallbackParams, TwoFactorCallbackResponse as Reply,
    },
    dev::{
        app_ids::AppIdsApi, developer_session::DeveloperSession, devices::DevicesApi,
        teams::TeamsApi,
    },
    sideload::{builder::MaxCertsBehavior, cert_identity::CertificateIdentity},
    util::{callbacks::MaxCertsCallbackBox, storage::SideloadingStorage},
};
use rootcause::prelude::*;
use serde_json::{Value, json};
use std::io::{self, Write};

fn send(v: Value) -> Result<(), Report> {
    writeln!(io::stdout(), "{}", v)?;
    io::stdout().flush()?;
    Ok(())
}
fn input() -> Result<Value, Report> {
    let mut line = String::new();
    if io::stdin().read_line(&mut line)? == 0 {
        bail!("Cancelled");
    }
    Ok(serde_json::from_str(&line)?)
}
struct Vault;
impl SideloadingStorage for Vault {
    fn store(&self, key: &str, value: &str) -> Result<(), Report> {
        send(json!({"event":"store","key":key,"value":value}))?;
        if input()? != true {
            bail!("Storage failure");
        }
        Ok(())
    }
    fn retrieve(&self, key: &str) -> Result<Option<String>, Report> {
        send(json!({"event":"read","key":key}))?;
        Ok(input()?.as_str().map(String::from))
    }
    fn delete(&self, key: &str) -> Result<bool, Report> {
        send(json!({"event":"delete","key":key}))?;
        Ok(input()? == true)
    }
}
async fn factor(p: TwoFactorCallbackParams) -> Result<Reply, Report> {
    let sms = p
        .numbers
        .iter()
        .map(|n| json!({"id":n.id,"suffix":n.last_two_digits}))
        .collect::<Vec<_>>();
    send(json!({"event":"verify","sms":sms,"retry":p.last_error.is_some()}))?;
    let response = input()?;
    if let Some(id) = response["sms"].as_u64() {
        if p.numbers.iter().any(|n| n.id as u64 == id) {
            return Ok(Reply::SendSms(id as u32));
        }
    }
    if response["devices"] == true {
        return Ok(Reply::SendToDevices);
    }
    Ok(match response["code"].as_str() {
        Some(s) if s.len() == 6 && s.bytes().all(|c| c.is_ascii_digit()) => {
            Reply::SubmitCode(s.to_owned())
        }
        _ => Reply::Abort,
    })
}
fn stage(s: &str) -> Result<(), Report> {
    send(json!({"event":"stage","text":s}))
}

async fn provision() -> Result<(), Report> {
    let request = input()?;
    let email = request["email"].as_str().unwrap_or_default();
    let bundle = request["bundle"].as_str().unwrap_or_default();
    let device = request["device"].as_str().unwrap_or_default();
    if email.is_empty() || bundle.is_empty() {
        bail!("Missing input");
    }
    stage("Signing in to Apple")?;
    let provider = RemoteV3AnisetteProvider::default_provider()?.set_storage(Box::new(Vault));
    let mut account = AppleAccount::builder(email)
        .anisette_provider(provider)
        .login(request["password"].as_str().unwrap_or_default(), factor)
        .await?;
    stage("Loading Apple development teams")?;
    let mut session = DeveloperSession::from_account(&mut account).await?;
    let teams = session.list_teams().await?;
    if teams.is_empty() {
        bail!("No teams");
    }
    let choices = teams
        .iter()
        .map(|team| json!({"id":team.team_id,"name":team.name}))
        .collect::<Vec<_>>();
    send(json!({"event":"team","teams":choices}))?;
    let choice = input()?;
    let Some(team) = teams.iter().find(|t| choice == t.team_id) else {
        bail!("No selection")
    };
    if device.is_empty() {
        stage("Checking registered devices")?;
        if !session
            .list_devices(team, None)
            .await?
            .iter()
            .any(|d| !d.device_number.is_empty() && d.status.as_deref() != Some("disabled"))
        {
            send(json!({"event":"noDevices"}))?;
            return Ok(());
        }
    } else {
        stage("Registering the paired iPhone")?;
        session
            .ensure_device_registered(team, "iPhone", device, None)
            .await?;
    }
    stage("Preparing the development certificate")?;
    let identity = CertificateIdentity::retrieve(
        "iDevTools Studio",
        email,
        &mut session,
        team,
        &Vault,
        &MaxCertsBehavior::<MaxCertsCallbackBox>::Error,
    )
    .await?;
    stage("Registering the bundle identifier")?;
    let ids = session.list_app_ids(team, None).await?;
    let app = match ids.app_ids.into_iter().find(|a| a.identifier == bundle) {
        Some(a) => a,
        None => {
            session
                .add_app_id(
                    team,
                    &format!("Studio {}", bundle.replace('.', " ")),
                    bundle,
                    None,
                )
                .await?
        }
    };
    stage("Downloading the provisioning profile")?;
    let profile = session
        .download_team_provisioning_profile(team, &app, None)
        .await?;
    let p12 = identity
        .as_p12(request["passphrase"].as_str().unwrap_or_default())
        .await?;
    let bytes: &[u8] = profile.encoded_profile.as_ref();
    send(
        json!({"event":"identity","team":team.team_id,"p12":STANDARD.encode(p12),"profile":STANDARD.encode(bytes)}),
    )
}
#[tokio::main(worker_threads = 2)]
async fn main() {
    let _ = rustls::crypto::ring::default_provider().install_default();
    if std::env::args().nth(1).as_deref() == Some("--check") {
        let ok = RemoteV3AnisetteProvider::default_provider().is_ok();
        println!("{}", if ok { "ready" } else { "TLS setup failed" });
        return;
    }
    if let Err(e) = provision().await {
        let mut code = None;
        for node in e.iter_reports() {
            match node.downcast_current_context::<isideload::SideloadError>() {
                Some(isideload::SideloadError::AuthWithMessage(n, _))
                | Some(isideload::SideloadError::DeveloperError(n, _)) => {
                    code = Some(*n);
                    break;
                }
                _ => {}
            }
        }
        let _ = send(json!({"event":"failure","code":code}));
        std::process::exit(1)
    }
}
