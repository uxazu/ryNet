//! Draws the window in all its states without a screen, a core or a network.
//! `RYNET_GALLERY=<folder> cargo test gallery`

use std::cell::Cell;
use std::rc::Rc;
use std::time::Duration;

use slint::platform::software_renderer::{MinimalSoftwareWindow, RepaintBufferType};
use slint::platform::{Platform, PlatformError, WindowAdapter};
use slint::{ComponentHandle, PhysicalSize, Rgb8Pixel, SharedPixelBuffer};

use crate::app::{ALL, App, Phase};
use crate::model::{Ping, Server, Sub};
use crate::view::{self, Ui};

struct Stage {
    window: Rc<MinimalSoftwareWindow>,
    now: Rc<Cell<u64>>,
}

impl Platform for Stage {
    fn create_window_adapter(&self) -> Result<Rc<dyn WindowAdapter>, PlatformError> {
        Ok(self.window.clone())
    }

    fn duration_since_start(&self) -> Duration {
        Duration::from_millis(self.now.get())
    }
}

fn servers() -> Vec<Server> {
    let all = [
        ("🇳🇱", "Амстердам", "VLESS · Reality", 41),
        ("🇩🇪", "Франкфурт", "Hysteria 2", 38),
        ("🇫🇮", "Хельсинки", "VLESS · Reality", 29),
        ("🇸🇪", "Стокгольм", "Trojan", 33),
        ("🇫🇷", "Париж", "VLESS · XHTTP", 52),
        ("🇵🇱", "Варшава", "Shadowsocks", 47),
        ("🇬🇧", "Лондон", "VLESS · Reality", 58),
        ("🇺🇸", "Нью-Йорк", "Hysteria 2", 121),
        ("🇯🇵", "Токио", "VLESS · Reality", 214),
    ];
    let one = |(flag, name, kind, _): &(&str, &str, &str, i64)| Server {
        remarks: format!("{flag} {name}"),
        name: name.to_string(),
        flag: flag.to_string(),
        kind: kind.to_string(),
        supported: true,
        server: "example.com:443".into(),
        ..Default::default()
    };
    all.iter().map(one).collect()
}

#[test]
fn gallery() {
    let Some(dir) = std::env::var_os("RYNET_GALLERY").map(std::path::PathBuf::from) else { return };
    std::fs::create_dir_all(&dir).unwrap();
    crate::util::set_ru(true);
    let now = Rc::new(Cell::new(1000));
    let window = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(Stage { window: window.clone(), now: now.clone() })).unwrap();

    let mut app = App::new(Ui::default());
    app.subs = vec![Sub { id: "a".into(), url: "https://example.com/s".into(), title: Some("Моя подписка".into()), ..Default::default() }];
    app.settings.sub = Some("a".into());
    app.settings.theme = "dark".into();
    app.servers = servers();
    app.servers_sub = "a".into();
    app.settings.profile = Some(app.servers[0].remarks.clone());
    app.pings = [41, 38, 29, 33, 52, 47, 58, 121, 214]
        .iter()
        .zip(&app.servers)
        .map(|(ms, s)| (s.remarks.clone(), Ping { ms: Some(*ms), ..Default::default() }))
        .collect();
    app.visible = true;
    view::prepare(&mut app);

    let run = |ms: u64| {
        for _ in 0..ms / 20 {
            now.set(now.get() + 20);
            slint::platform::update_timers_and_animations();
        }
    };
    let shot = |app: &mut App, name: &str, w: u32, h: u32, wait: u64| {
        window.set_size(PhysicalSize::new(w, h));
        app.ui.compact = w < 600;
        app.ui.split = w >= 1000;
        app.ui.cols = (w as usize / 308).max(1);
        view::sync(app, ALL);
        let mut pixels = SharedPixelBuffer::<Rgb8Pixel>::new(w, h);
        // The first pass makes what has just appeared, its animations start after it.
        for wait in [0, 60, wait] {
            run(wait);
            window.request_redraw();
            window.draw_if_needed(|r| {
                r.render(pixels.make_mut_slice(), w as usize);
            });
        }
        image::save_buffer(dir.join(format!("{name}.png")), pixels.as_bytes(), w, h, image::ColorType::Rgb8).unwrap();
    };

    let modes: [(&str, fn(&mut App)); 6] = [
        ("closed", |a| (a.phase, a.sealed) = (Phase::Off, true)),
        ("connecting", |a| a.phase = Phase::Wait),
        ("on", |a| {
            a.phase = Phase::On;
            a.since = crate::util::now_ms() - 5_025_000;
            (a.download, a.upload) = (1_288_490_188, 87_031_808);
            (a.exit_ip, a.exit_flag) = ("185.107.56.21".into(), "🇳🇱".into());
        }),
        ("down", |a| a.server_down = true),
        ("failed", |a| {
            (a.phase, a.server_down, a.blocked) = (Phase::Fail, false, true);
            a.failure = "Таймаут подключения".into();
        }),
        ("open", |a| (a.phase, a.blocked, a.sealed, a.direct_ok) = (Phase::Off, false, false, true)),
    ];
    for theme in ["dark", "light"] {
        app.settings.theme = theme.into();
        for (name, set) in &modes {
            set(&mut app);
            shot(&mut app, &format!("{theme}-{name}"), 1100, 720, 1600);
            if theme == "dark" {
                shot(&mut app, &format!("small-{name}"), 390, 720, 1600);
                shot(&mut app, &format!("least-{name}"), 340, 460, 1600);
                shot(&mut app, &format!("middle-{name}"), 780, 560, 1600);
            }
        }
        (app.phase, app.sealed, app.direct_ok, app.failure) = (Phase::Off, true, false, String::new());
        for page in ["servers", "routes", "log", "settings", "link"] {
            app.nav = if page == "link" { "settings" } else { page }.into();
            app.settings_page = match page {
                "settings" => "App".into(),
                "link" => "Network".into(),
                _ => String::new(),
            };
            shot(&mut app, &format!("{theme}-{page}"), 1100, 720, 1600);
            if theme == "dark" {
                shot(&mut app, &format!("small-{page}"), 390, 720, 1600);
            }
        }
        app.nav = "home".into();
    }
    app.settings.chain = true;
    shot(&mut app, "dark-chain", 1100, 720, 1600);
    app.adding = true;
    shot(&mut app, "dark-intro", 1100, 720, 1600);
    shot(&mut app, "small-intro", 390, 720, 1600);
    shot(&mut app, "least-intro", 340, 460, 1600);
    crate::dialogs::add(&mut app);
    shot(&mut app, "dark-add", 1100, 720, 1600);
    app.turn_guard(false);
    shot(&mut app, "dark-ask", 1100, 720, 1600);
    crate::dialogs::act(&mut app, "close", "");
    crate::dialogs::act(&mut app, "close", "");
    app.adding = false;
    app.settings.theme = "dark".into();
    shot(&mut app, "dark-back", 1100, 720, 1600);
    app.phase = Phase::Wait;
    shot(&mut app, "morph-1", 1100, 720, 160);
    app.phase = Phase::On;
    shot(&mut app, "morph-2", 1100, 720, 160);
    assert!(app.ui.win.as_ref().is_some_and(|w| w.window().size().width == 1100));
}
