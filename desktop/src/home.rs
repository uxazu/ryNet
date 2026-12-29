use crate::app::{App, Phase};
use crate::list::{C, SEP, ping_text};
use crate::model::by_remarks;
use crate::util::*;
use crate::view::{S, Ui};

pub struct Reason {
    pub title: String,
    pub hint: String,
    pub details: String,
}

pub fn intro(app: &App) -> bool {
    app.adding || (app.subs.is_empty() && !matches!(app.nav.as_str(), "settings" | "routes" | "log"))
}

fn sub_shown(app: &App) -> String {
    let live = app.phase == Phase::On && !app.connected_server.sub.is_empty();
    let id = if live { app.connected_server.sub.clone() } else { app.current_id() };
    app.sub_name(&id)
}

fn place(app: &App, split: bool) -> String {
    if app.phase == Phase::Off && app.pause.on {
        return crate::pause::about();
    }
    let set = &app.settings;
    if app.phase == Phase::On && set.conn_mode == "proxy" && !set.system_proxy {
        return t("Локальный прокси 127.0.0.1:%1 (системный выкл)", "Local proxy 127.0.0.1:%1 (system proxy off)")
            .replace("%1", &set.port.to_string());
    }
    let name = if split && !set.chain && !set.auto_select { card(app).name } else { sub_shown(app) };
    if name.chars().count() > 24 { left(&name, 23) + "…" } else { name }
}

pub fn port_busy(message: &str) -> bool {
    let low = message.trim().to_lowercase();
    (low.starts_with("порт ") && low.ends_with(" занят"))
        || (low.starts_with("port ") && low.ends_with(" is busy"))
        || low.starts_with("не удалось открыть порт")
        || low.starts_with("couldn't open port")
}

pub fn reason(message: &str) -> Reason {
    let m = message.trim();
    let low = m.to_lowercase();
    let has = |parts: &[&str]| parts.iter().any(|p| low.contains(&p.to_lowercase()));
    let update = || t("Обновите подписку или выберите другой сервер", "Update the subscription or choose another server");
    let other = || t("Выберите другой сервер", "Choose another server");
    let net = || t("Проверьте интернет или выберите другой сервер", "Check the internet or choose another server");
    let failed = || t("Не удалось подключиться", "Couldn't connect");
    let made = |title: String, hint: String| {
        let details = if m != title { m.to_string() } else { String::new() };
        Reason { title, hint, details }
    };
    if m.is_empty() {
        return made(failed(), net());
    }
    if has(&["Не выбран сервер", "No server selected"]) {
        let (title, hint) = (t("Сервер не выбран", "No server selected"), t("Выберите сервер в списке", "Choose a server in the list"));
        return Reason { title, hint, details: String::new() };
    }
    if port_busy(m) {
        let hint = if low.starts_with("не удалось") || low.starts_with("couldn't") {
            t("Смените порт в настройках", "Change the port in settings")
        } else {
            t("Закройте другую программу или смените порт в настройках", "Close the other program or change the port in settings")
        };
        return made(before(m, ": ").to_string(), hint);
    }
    if m.starts_with("Цепочка:") || m.starts_with("Chain:") {
        return made(
            t("Цепочка не работает", "The chain isn't working"),
            t("Выберите другой входной сервер или отключите цепочку", "Choose another entry server or turn off the chain"),
        );
    }
    if has(&["ключ REALITY", "REALITY key"]) {
        return made(t("Сервер отклонил ключ", "The server rejected the key"), update());
    }
    if has(&["Неверный пароль", "неверный UUID", "Wrong password", "wrong UUID"]) {
        return made(t("Сервер не принял пароль", "The server rejected the password"), update());
    }
    if has(&["Сертификат", "certificate"]) {
        return made(t("Сертификат не прошёл проверку", "Certificate check failed"), update());
    }
    if has(&[
        "отказал в TLS",
        "не по TLS",
        "чужим TLS",
        "Маска не подошла",
        "foreign TLS",
        "mask did not match",
        "ошибкой HTTP",
        "HTTP/2",
        "не так, как ждали",
        "rejected TLS",
        "answer with TLS",
        "HTTP error",
        "Unexpected server reply",
    ]) {
        return made(t("Сервер не принял настройки", "The server rejected the settings"), update());
    }
    if has(&["Разрыв TLS", "блокировк", "TLS dropped", "blocking"]) {
        return made(
            t("Похоже на блокировку", "Looks like blocking"),
            t("Попробуйте другой сервер или протокол", "Try another server or protocol"),
        );
    }
    if has(&["Таймаут", "Timeout"]) {
        return made(t("Сервер не отвечает", "The server isn't responding"), net());
    }
    if has(&["отклонил соединение", "refused the connection"]) {
        return made(t("Сервер не принимает соединения", "The server refuses connections"), other());
    }
    if has(&[
        "закрыл соединение",
        "оборвал поток",
        "Соединение прервано",
        "closed the connection",
        "dropped the stream",
        "Connection aborted",
    ]) {
        return made(t("Сервер оборвал соединение", "The server dropped the connection"), update());
    }
    if has(&["Нет сети", "Нет доступа к сети", "No network"]) {
        return made(t("Нет сети", "No network"), t("Проверьте подключение к интернету", "Check your internet connection"));
    }
    if has(&["Нет прав на режим", "No permission for"]) {
        return made(
            t("Нужны права для режима «Весь трафик»", "“All traffic” mode needs permission"),
            t("Разрешите режим в настройках или включите прокси", "Allow the mode in settings or switch to proxy"),
        );
    }
    if has(&["на macOS пока", "on macOS yet"]) {
        return made(
            t("На macOS работает только режим прокси", "Only proxy mode is available on macOS"),
            t("Включите прокси на главной", "Switch to proxy on the home screen"),
        );
    }
    if has(&["уже подключён в другом сеансе", "already connected in another"]) {
        return made(
            t("anet уже подключён в другом сеансе", "anet is already connected in another session"),
            t("Сначала отключите его там", "Disconnect it there first"),
        );
    }
    if has(&["недоступен", "unreachable", "not available"]) {
        return made(t("Нет связи с сервером", "Can't reach the server"), net());
    }
    if has(&["(DNS)"]) {
        return made(
            t("Адрес сервера не найден", "Server address not found"),
            t("Проверьте интернет или обновите подписку", "Check the internet or update the subscription"),
        );
    }
    if has(&["Неправильная конфигурация", "Invalid configuration"]) {
        return made(t("Сервер настроен неверно", "The server is misconfigured"), update());
    }
    if has(&["Не поддерживается", "not supported"]) {
        return made(t("Сервер не поддерживается", "The server is not supported"), other());
    }
    if has(&["адаптер", "интерфейс", "adapter", "interface"]) {
        let hint = t("Перезапустите приложение или компьютер", "Restart the app or the computer");
        return made(before(before(m, " ("), ": ").to_string(), hint);
    }
    if has(&["Служба VPN остановилась", "VPN service stopped", "режим «Весь трафик» остановился", "mode stopped"])
    {
        return made(t("Подключение прервалось", "The connection was interrupted"), t("Попробуйте ещё раз", "Try again"));
    }
    let head = before(m, ": ").trim();
    let mut c = head.chars();
    let title = match c.next() {
        Some(_) if head.starts_with("anet") => head.to_string(),
        Some(f) if !head.starts_with("Ошибка") && !head.starts_with("Error") => f.to_uppercase().chain(c).collect(),
        _ => failed(),
    };
    made(title, net())
}

fn card(app: &App) -> C {
    let live = app.phase == Phase::On && !app.connected_server.remarks.is_empty();
    let (sub, remarks) =
        if live { (app.connected_server.sub.clone(), app.connected_server.remarks.clone()) } else { (app.current_id(), app.profile()) };
    let own = app.is_current(&sub);
    let found = if own { by_remarks(&app.servers, &remarks) } else { None };
    if remarks.is_empty() || (found.is_none() && !live) {
        return C { name: t("Выберите сервер", "Choose a server"), ..Default::default() };
    }
    let (name, flag, kind, about) = match found {
        Some(s) => (s.name.clone(), s.flag.clone(), s.kind.clone(), s.description.clone()),
        None => (app.connected_server.name.clone(), app.connected_server.flag.clone(), String::new(), String::new()),
    };
    let auto = app.settings.auto_select;
    let line = match app.settings.server_info.as_str() {
        _ if auto => [t("авто", "auto"), app.sub_name(&sub)].into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(" · "),
        "description" if !about.is_empty() => about,
        "none" => String::new(),
        _ => kind,
    };
    let (ping, tone) = ping_text(app.pings_of(&sub).get(&remarks));
    let waiting = own && app.waiting.contains(&remarks);
    let id = if own { remarks } else { format!("{sub}{SEP}{remarks}") };
    C { id, name, line, flag, ping, tone, waiting, ..Default::default() }
}

fn chain(app: &App) -> C {
    match app.chain_name() {
        Some((flag, name)) => C { flag, name, line: t("Вход:", "Entry:"), ..Default::default() },
        None => C { line: t("Выберите вход цепочки", "Choose chain entry"), ..Default::default() },
    }
}

pub fn fill(app: &App, ui: &mut Ui, s: &S) {
    let status = app.status();
    s.set_status(status);
    s.set_blocked(app.stuck());
    s.set_exposed(app.phase == Phase::Off && (app.direct_ok || app.exposed()));
    s.set_guard(app.guard_state());
    s.set_direct(if !App::STRICT || status == 2 { 0 } else if app.direct_ok { 2 } else { app.sealed as i32 });
    s.set_down(status == 2 && app.server_down);
    let title = match status {
        2 if !app.server_down => t("Подключено", "Connected"),
        _ => app.status_title(),
    };
    s.set_title(title.into());
    if status == 3 {
        let r = reason(&app.failure);
        let closed = || t("VPN не подключён — трафик закрыт", "VPN not connected — traffic blocked");
        s.set_place(r.title.into());
        s.set_why(if app.blocked { closed() } else { r.hint }.into());
        s.set_details(r.details.into());
        s.set_port_busy(!app.blocked && port_busy(&app.failure));
    } else {
        let text = match () {
            () if status != 0 => place(app, false),
            () if app.direct_ok => t("Трафик идёт мимо VPN, ваш IP виден", "Traffic skips the VPN, your IP is visible"),
            () if app.exposed() => t("Разрешите режим «Весь трафик» в настройках", "Allow \"All traffic\" mode in settings"),
            () if app.sealed => t("Откроется, когда подключится VPN", "Opens when the VPN connects"),
            () => place(app, false),
        };
        s.set_place(text.into());
    }
    if status == 1 {
        s.set_why(app.retry_text().into());
    }
    s.set_exit_ip(app.exit_ip.as_str().into());
    s.set_exit_known(!app.exit_flag.is_empty());
    s.set_exit_flag(ui.pic(&app.exit_flag));
    s.set_mode((app.settings.conn_mode == "proxy") as i32);
    let lost = app.lists.missing;
    let alert = if lost {
        t(
            "Списки российских сайтов не загружены\u{a0}— пока они идут через VPN",
            "Russian site lists aren't loaded — those sites go through the VPN for now",
        )
    } else {
        Some(app.expiry_alert()).filter(|a| *a != ui.alert_hidden).unwrap_or_default()
    };
    s.set_alert(alert.into());
    s.set_alert_lists(lost);
    s.set_alert_busy(app.lists.busy);
    let set = &app.settings;
    s.set_card_used(set.chain || set.auto_select);
    s.set_card(ui.cell(&card(app)));
    s.set_chain(set.chain);
    s.set_chain_cell(ui.cell(&if set.chain { chain(app) } else { C::default() }));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reasons() {
        set_ru(true);
        assert_eq!(reason("Таймаут подключения").title, "Сервер не отвечает");
        assert_eq!(reason("Ошибка чтения: код 5").title, "Не удалось подключиться");
        assert_eq!(reason("Ошибка чтения: код 5").details, "Ошибка чтения: код 5");
        assert_eq!(reason("").details, "");
        assert_eq!(reason("Нет прав на режим «Весь трафик»: разрешите его в настройках").title, "Нужны права для режима «Весь трафик»");
        assert_eq!(reason("anet уже подключён в другом сеансе Windows или в терминале").title, "anet уже подключён в другом сеансе");
        assert_eq!(reason("anet не отвечает").title, "anet не отвечает");
        assert!(reason("Не выбран сервер").details.is_empty());
        assert!(reason("Порт 10808 занят").hint.contains("смените порт"));
    }
}
