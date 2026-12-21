//! Crash reports kept on the device until the shop chooses to send them. Nothing leaves the app on its own.
//!
//! A Rust panic inside an FFI call reaches the platform as an exception, which kills the app only if
//! nothing catches it. So the panic hook only remembers the panic, and the platform's own crash hook
//! writes the report with it. A panic the app recovers from never shows the shop a report.

use std::path::{Path, PathBuf};
use std::sync::{Mutex, Once};

use mekha_core::store::SCHEMA_VERSION;

const ISSUES: &str = "https://github.com/RightTechLab/mekha/issues/new";
/// GitHub refuses longer URLs; the share button still sends the whole report.
const MAX_URL: usize = 7_500;

static LAST_PANIC: Mutex<Option<String>> = Mutex::new(None);
static HOOK: Once = Once::new();

/// Facts about the build and the device. Nothing in it names the shop, its menu or its money.
#[derive(uniffi::Record, Clone, Debug)]
pub struct CrashContext {
    pub app_version: String,
    pub device: String,
    pub os: String,
    pub screen: String,
}

/// Remembers each panic's message and place for the next crash report, then runs the previous hook.
#[uniffi::export]
pub fn install_panic_hook() {
    HOOK.call_once(|| {
        let previous = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            let message = info
                .payload()
                .downcast_ref::<&str>()
                .map(|s| s.to_string())
                .or_else(|| info.payload().downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "(no message)".into());
            let place = info.location().map(|l| format!(" at {}:{}:{}", l.file(), l.line(), l.column())).unwrap_or_default();
            *LAST_PANIC.lock().unwrap_or_else(|e| e.into_inner()) = Some(format!("{message}{place}"));
            previous(info);
        }));
    });
}

fn report_path(dir: &str) -> PathBuf {
    Path::new(dir).join("crash").join("last.txt")
}

/// Called from the platform's crash hook, just before the app dies. Overwrites any earlier report.
#[uniffi::export]
pub fn record_crash(dir: String, context: CrashContext, trace: String) {
    let panic = LAST_PANIC.lock().unwrap_or_else(|e| e.into_inner()).clone();
    let mut report = format!(
        "Mekha {}\nDevice: {}\nOS: {}\nSchema: {SCHEMA_VERSION}\nScreen: {}\n",
        context.app_version, context.device, context.os, context.screen
    );
    if let Some(p) = panic {
        report.push_str(&format!("\nLast Rust panic: {p}\n"));
    }
    report.push_str(&format!("\n{trace}\n"));
    let path = report_path(&dir);
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(path, report);
}

/// The report the last crash left behind, if the shop has not yet sent or dismissed it.
#[uniffi::export]
pub fn pending_crash_report(dir: String) -> Option<String> {
    std::fs::read_to_string(report_path(&dir)).ok()
}

#[uniffi::export]
pub fn clear_crash_report(dir: String) {
    let _ = std::fs::remove_file(report_path(&dir));
}

/// Panics on purpose, so a dev build can prove the report path end to end. The app offers it only in dev builds.
#[uniffi::export]
pub fn panic_for_test() {
    panic!("crash test from the dev menu");
}

/// A link that opens a new GitHub issue with `report` filled in, cut short if GitHub would refuse it.
#[uniffi::export]
pub fn crash_issue_url(report: String) -> String {
    let title = report.lines().next().unwrap_or("Mekha").to_string() + " crashed";
    let url = |body: &str| format!("{ISSUES}?title={}&body={}", encode(&title), encode(&format!("```\n{body}\n```")));
    let mut body: &str = &report;
    let mut cut = false;
    loop {
        let link = url(&if cut { format!("{body}\n[cut short: share the file for the whole report]") } else { body.to_string() });
        if link.len() <= MAX_URL || body.is_empty() {
            return link;
        }
        let keep = body.char_indices().nth(body.chars().count() * 9 / 10).map_or(0, |(i, _)| i);
        body = &body[..keep];
        cut = true;
    }
}

fn encode(text: &str) -> String {
    text.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn context() -> CrashContext {
        CrashContext { app_version: "2.1.0".into(), device: "iPhone15,2".into(), os: "iOS 18.1".into(), screen: "checkout".into() }
    }

    fn dir(name: &str) -> String {
        let dir = std::env::temp_dir().join(format!("mekha-crash-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        dir.to_string_lossy().into()
    }

    #[test]
    fn a_panic_through_ffi_lands_in_the_next_report_with_its_place() {
        install_panic_hook();
        let caught = std::panic::catch_unwind(|| {
            let empty: Option<u8> = None;
            empty.expect("menu row vanished")
        });
        assert!(caught.is_err());

        let d = dir("panic");
        assert_eq!(pending_crash_report(d.clone()), None, "no report before a crash");
        record_crash(d.clone(), context(), "kotlin.IllegalStateException: boom\n\tat App".into());
        let report = pending_crash_report(d.clone()).expect("report written");
        assert!(report.starts_with("Mekha 2.1.0\nDevice: iPhone15,2\nOS: iOS 18.1\n"), "{report}");
        assert!(report.contains(&format!("Schema: {SCHEMA_VERSION}")), "{report}");
        assert!(report.contains("Screen: checkout"), "{report}");
        assert!(report.contains("Last Rust panic: menu row vanished at mekha-ffi/rust/src/crash.rs:"), "{report}");
        assert!(report.contains("IllegalStateException: boom"), "{report}");

        clear_crash_report(d.clone());
        assert_eq!(pending_crash_report(d), None, "cleared");
    }

    #[test]
    fn the_issue_link_carries_title_and_body_and_stays_short_enough() {
        let url = crash_issue_url("Mekha 2.1.0\nDevice: x\n\nเมนู & ราคา".into());
        assert!(url.starts_with("https://github.com/RightTechLab/mekha/issues/new?title=Mekha%202.1.0%20crashed&body=%60%60%60%0AMekha"), "{url}");
        assert!(url.contains("%E0%B9%80%E0%B8%A1"), "Thai is percent-encoded as UTF-8: {url}");
        assert!(url.contains("%20%26%20"), "& in the body cannot end the parameter: {url}");

        let long = format!("Mekha 2.1.0\n{}", "\tat com.mekha.app.Deep.frame(Deep.kt:1)\n".repeat(2_000));
        let url = crash_issue_url(long);
        assert!(url.len() <= MAX_URL, "{} chars", url.len());
        assert!(url.contains("cut%20short"), "says it was cut");
        assert!(url.ends_with("%60%60%60"), "the code fence still closes");
    }
}
