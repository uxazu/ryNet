use crate::app::{App, Phase};
use crate::net::{self, Medium};
use crate::rt::{self, Alarm};
use crate::util::*;

const SETTLE_MS: u64 = 5000;
const LOCK_OFF_MS: u64 = 30 * 60_000;
const LOCKED: u8 = 1;
#[cfg(windows)]
const DARK: u8 = 2;

#[derive(Default)]
pub struct Pause {
    pub on: bool,
    seen: Medium,
    away: u8,
    settle: Alarm,
    off: Alarm,
}

impl Pause {
    pub fn fresh(&mut self) {
        self.on = false;
        self.seen = net::current().1;
        self.settle.stop();
    }
}

fn enters(was: Medium, now: Medium) -> bool {
    now == Medium::Wifi && !matches!(was, Medium::Wifi | Medium::Unknown)
}

pub fn title() -> String {
    t("VPN на паузе · Wi-Fi", "VPN paused · Wi-Fi")
}

pub fn about() -> String {
    if App::STRICT {
        return t("Интернет закрыт, пока вы не выйдете из Wi-Fi или не включите VPN", "The internet is closed until you leave Wi-Fi or turn on the VPN");
    }
    t("Включится снова после отключения от Wi-Fi", "Comes back when you leave Wi-Fi")
}

impl App {
    pub fn watch_screen(&mut self) {
        if self.settings.lock_off {
            sys::watch();
        }
        self.arm_lock_off();
    }

    pub fn settle_medium(&mut self) {
        self.pause.settle.once(SETTLE_MS, App::medium_settled);
    }

    fn medium_settled(&mut self) {
        let now = net::current().1;
        if now == Medium::Unknown {
            return;
        }
        let was = std::mem::replace(&mut self.pause.seen, now);
        if self.pause.on && now != Medium::Wifi {
            self.pause.on = false;
            self.connect();
        } else if self.settings.wifi_pause && enters(was, now) && matches!(self.phase, Phase::On | Phase::Wait) {
            self.disconnect();
            self.pause.on = true;
            self.alert(&title(), &about());
        }
    }

    pub fn pause_setting(&mut self) {
        if !self.settings.wifi_pause && std::mem::take(&mut self.pause.on) {
            self.mark(crate::app::CONN);
        }
        self.watch_screen();
    }

    fn screen(&mut self, what: u8, on: bool) {
        self.pause.away = match (on, what) {
            (true, _) => self.pause.away | what,
            (false, LOCKED) => 0,
            (false, _) => self.pause.away & !what,
        };
        self.arm_lock_off();
    }

    fn arm_lock_off(&mut self) {
        if self.pause.away == 0 || !self.settings.lock_off {
            self.pause.off.stop();
        } else if !self.pause.off.active() {
            self.pause.off.once(LOCK_OFF_MS, |app| {
                if matches!(app.phase, Phase::On | Phase::Wait) || app.pause.on {
                    app.pause.on = false;
                    app.disconnect();
                }
            });
        }
    }
}

fn tell(what: u8, on: bool) {
    rt::post(move |app| app.screen(what, on));
}

#[cfg(target_os = "linux")]
mod sys {
    use super::{LOCKED, tell};
    use rv_dbus::{Bus, V};
    use std::sync::Once;

    const LOGIN: &str = "org.freedesktop.login1";
    const PROPS: &str = "org.freedesktop.DBus.Properties";

    pub fn watch() {
        static ONCE: Once = Once::new();
        ONCE.call_once(|| {
            std::thread::spawn(desktop);
            std::thread::spawn(session);
        });
    }

    fn desktop() {
        let Some(mut bus) = Bus::session() else { return };
        if !bus.listen("type='signal',member='ActiveChanged'") {
            return;
        }
        while let Some(m) = bus.next_signal() {
            if let (true, Some(V::Bool(on))) = (m.iface.to_ascii_lowercase().ends_with(".screensaver"), m.body.first()) {
                tell(LOCKED, *on);
            }
        }
    }

    fn session() {
        let Some(mut bus) = Bus::system() else { return };
        let Ok(id) = std::env::var("XDG_SESSION_ID") else { return };
        let own = bus.call(LOGIN, "/org/freedesktop/login1", "org.freedesktop.login1.Manager", "GetSession", &[V::str(&id)], 5000);
        let Some(path) = own.and_then(|v| Some(v.first()?.text()?.to_string())) else { return };
        if !bus.listen(&format!("type='signal',interface='{PROPS}',member='PropertiesChanged',path='{path}'")) {
            return;
        }
        while let Some(m) = bus.next_signal() {
            if let Some(V::Bool(on)) = m.body.get(1).and_then(|p| p.get("LockedHint")).map(V::plain) {
                tell(LOCKED, *on);
            }
        }
    }
}

#[cfg(windows)]
mod sys {
    pub fn watch() {}
}

#[cfg(windows)]
pub fn attach(window: windows_sys::Win32::Foundation::HWND) {
    use windows_sys::Win32::System::Power::RegisterPowerSettingNotification;
    use windows_sys::Win32::System::RemoteDesktop::{NOTIFY_FOR_THIS_SESSION, WTSRegisterSessionNotification};
    use windows_sys::Win32::System::SystemServices::GUID_SESSION_DISPLAY_STATUS;
    use windows_sys::Win32::UI::WindowsAndMessaging::DEVICE_NOTIFY_WINDOW_HANDLE;
    unsafe {
        WTSRegisterSessionNotification(window, NOTIFY_FOR_THIS_SESSION);
        RegisterPowerSettingNotification(window, &GUID_SESSION_DISPLAY_STATUS, DEVICE_NOTIFY_WINDOW_HANDLE);
    }
}

#[cfg(windows)]
pub fn heard(m: u32, w: usize, l: isize) {
    use windows_sys::Win32::System::Power::POWERBROADCAST_SETTING;
    use windows_sys::Win32::UI::WindowsAndMessaging::*;
    match (m, w as u32) {
        (WM_WTSSESSION_CHANGE, WTS_SESSION_LOCK) => tell(LOCKED, true),
        (WM_WTSSESSION_CHANGE, WTS_SESSION_UNLOCK) => tell(LOCKED, false),
        (WM_POWERBROADCAST, PBT_POWERSETTINGCHANGE) => {
            if let Some(s) = unsafe { (l as *const POWERBROADCAST_SETTING).as_ref() } {
                tell(DARK, s.Data[0] == 0);
            }
        }
        _ => {}
    }
}

#[cfg(target_os = "macos")]
mod sys {
    pub fn watch() {}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_move_to_wifi_pauses() {
        assert!(enters(Medium::Ethernet, Medium::Wifi));
        assert!(enters(Medium::Mobile, Medium::Wifi));
        assert!(!enters(Medium::Wifi, Medium::Wifi));
        assert!(!enters(Medium::Unknown, Medium::Wifi));
        assert!(!enters(Medium::Ethernet, Medium::Mobile));
    }
}
