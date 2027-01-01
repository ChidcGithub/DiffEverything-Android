//! Android-only adapters. All output and scratch directories are chosen by the
//! parent app. The CLI is a short-lived executable, with no shell interpreter.
use anyhow::{Context, Result};
use chrono::{DateTime, FixedOffset, SecondsFormat, Utc};
use diff_core::{
    DiffReport,
    progress::ProgressHandle,
    render::{self, RenderOptions},
};
use git2::{Cred, CredentialType, FetchOptions, RemoteCallbacks, Repository, Sort};
use serde_json::{Map, Value, json};
use std::{
    env, fs,
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

// Keep one contiguous identity in the stripped PIE. The optimizer can split
// the short commit printed by --version into several immediate operands.
pub const BUILD_ID: &str = concat!(
    "\0DiffEverything/Android/v1:",
    env!("BUILD_TARGET"),
    ":",
    env!("CARGO_PKG_VERSION"),
    ":",
    env!("BUILD_COMMIT"),
    ":",
    env!("DE_ANDROID_UPSTREAM_REVISION"),
    "\0",
);

pub fn prepare_exports(report: &mut DiffReport) -> Result<Option<PathBuf>> {
    let Some(dir) = env::var_os("DE_EXPORT_DIR").map(PathBuf::from) else {
        return Ok(None);
    };
    fs::create_dir_all(&dir)?;
    if let Ok(name) = env::var("DE_LABEL_A") {
        report.left.path = name;
    }
    if let Ok(name) = env::var("DE_LABEL_B") {
        report.right.path = name;
    }
    fs::write(dir.join("report.diff"), render::unified::render(report))?;
    Ok(Some(dir))
}

pub fn write_exports(dir: &Path, report: &DiffReport, options: &RenderOptions) -> Result<()> {
    // Build one format at a time. The UI can reopen a report even if the user
    // subsequently upgrades an app, removes a file or revokes a URI grant.
    fs::write(
        dir.join("summary.json"),
        render::json::render_summary(report),
    )?;
    fs::write(dir.join("paths.txt"), crate::changed_paths_text(report))?;
    fs::write(
        dir.join("report.txt"),
        render::ansi::render(report, options),
    )?;
    fs::write(
        dir.join("report.ansi"),
        render::ansi::render(
            report,
            &RenderOptions {
                color: true,
                rich: true,
                ..*options
            },
        ),
    )?;
    fs::write(
        dir.join("report.md"),
        render::markdown::render_with_verdict(report, true),
    )?;
    fs::write(
        dir.join("report.html"),
        render::html::render_with_verdict(report, true),
    )?;
    Ok(())
}

// Android does not ship the git binary. libgit2 performs a bare clone without
// checking out a working tree or executing repository hooks.
pub fn prepare_repository(
    spec: &str,
    destination: &Path,
    progress: &ProgressHandle,
    timeout: Duration,
) -> Result<PathBuf> {
    if Path::new(spec).is_dir() {
        Repository::open(spec).context("invalid Git directory")?;
        return Ok(PathBuf::from(spec));
    }
    let url = url::Url::parse(spec).context("Git URL")?;
    anyhow::ensure!(
        matches!(url.scheme(), "https" | "http" | "ssh" | "git"),
        "unsupported Git URL"
    );
    let mut callbacks = RemoteCallbacks::new();
    let start = Instant::now();
    callbacks.transfer_progress(|p| {
        progress.set_message(&format!(
            "Git {}/{}",
            p.received_objects(),
            p.total_objects()
        ));
        start.elapsed() < timeout
    });
    let mut provided = false;
    callbacks.credentials(|address, suggested, methods| {
        let same = url::Url::parse(address).ok().is_some_and(|v| {
            v.scheme() == url.scheme()
                && v.host_str() == url.host_str()
                && v.port_or_known_default() == url.port_or_known_default()
        });
        if !same || provided {
            return Err(git2::Error::from_str("Git authentication failed"));
        }
        let user = env::var("DE_USER").unwrap_or_else(|_| suggested.unwrap_or("git").into());
        if methods.contains(CredentialType::USERNAME) {
            return Cred::username(&user);
        }
        provided = true;
        if methods.contains(CredentialType::USER_PASS_PLAINTEXT)
            && matches!(url.scheme(), "https" | "ssh")
        {
            if let Ok(password) = env::var("DE_PASSWORD") {
                return Cred::userpass_plaintext(&user, &password);
            }
        }
        Err(git2::Error::from_str("Git credentials unavailable"))
    });
    let mut fetch = FetchOptions::new();
    fetch.remote_callbacks(callbacks);
    let mut clone = git2::build::RepoBuilder::new();
    clone
        .bare(true)
        .fetch_options(fetch)
        .remote_create(|r, name, u| r.remote_with_fetch(name, u, "+refs/*:refs/*"));
    clone.clone(spec, destination).context("Git clone failed")?;
    Ok(destination.to_owned())
}

pub fn history_value(path: &Path) -> Result<Value> {
    let repo = Repository::open(path)?;
    let mut refs = Map::new();
    let mut walk = repo.revwalk()?;
    walk.set_sorting(Sort::TIME)?;
    for reference in repo.references()? {
        let reference = reference?;
        if let Some(id) = reference.resolve()?.target() {
            refs.insert(reference.name()?.to_owned(), json!(id.to_string()));
            if let Ok(commit) = reference.peel_to_commit() {
                walk.push(commit.id())?;
            }
        }
    }
    let head = match repo.head() {
        Ok(h) => {
            if let Some(id) = h.target() {
                walk.push(id)?;
            }
            if repo.head_detached()? {
                h.target().map(|o| o.to_string()).unwrap_or_default()
            } else {
                h.shorthand()?.to_owned()
            }
        }
        Err(_) => String::new(),
    };
    let mut count = 0usize;
    let mut commits = Map::new();
    for id in walk {
        let id = id?;
        count += 1;
        if count > 2000 {
            continue;
        }
        let commit = repo.find_commit(id)?;
        let a = commit.author();
        let time = a.when();
        let zone = FixedOffset::east_opt(time.offset_minutes().saturating_mul(60))
            .context("invalid Git author time zone")?;
        let iso = DateTime::<Utc>::from_timestamp(time.seconds(), 0)
            .map(|t| {
                t.with_timezone(&zone)
                    .to_rfc3339_opts(SecondsFormat::Secs, false)
            })
            .unwrap_or_default();
        commits.insert(id.to_string(), json!({
            "author": String::from_utf8_lossy(a.name_bytes()),
            "email": String::from_utf8_lossy(a.email_bytes()),
            "date": iso, "subject": String::from_utf8_lossy(commit.summary_bytes().unwrap_or_default())
        }));
    }
    let shown = commits.len();
    Ok(
        json!({"format":"git-history","head":head,"refs":refs,"commits":commits,
        "commit_count":count,"shown_commit_count":shown,"truncated":count>shown}),
    )
}
