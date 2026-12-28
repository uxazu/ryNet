use serde_json::{Value, json};

use super::*;
use crate::app::SETTINGS;
use crate::model::{PLUGIN, Sub};
use crate::{filepick, fmt, re};

#[derive(Default)]
pub struct Plugins {
    list: Vec<Obj>,
    ready: bool,
    opened: String,
    values: Obj,
    logs: Vec<Obj>,
    loading: String,
    tried: String,
}

struct Install {
    plugin: Obj,
    file: String,
    granted: Vec<String>,
    note: String,
}

fn failure(r: &Obj) -> Option<String> {
    r.get("error").and_then(Value::as_str).map(str::to_string)
}

pub fn reload(app: &mut App) {
    app.plugins("list", json!({}), None, |app, r| {
        app.plug.ready = true;
        match failure(&r) {
            Some(e) => app.say(e),
            None => app.plug.list = array(r.get("result")).iter().filter_map(Value::as_object).cloned().collect(),
        }
        auto(app);
        app.mark(SETTINGS);
    });
}

fn required(m: &Obj) -> bool {
    array(m.get("global")).iter().filter_map(Value::as_object).any(|f| bool_of(f, "required", false))
}

fn auto(app: &mut App) {
    if app.settings_page != "Plugin" {
        return;
    }
    let Some(p) = app.plug.current().filter(|p| bool_of(p, "enabled", false)) else { return };
    let (m, id) = (manifest(p), id_of(p));
    if bool_of(m, "servers", false) && !required(m) && app.plug.tried != id && from(app, &id).is_none() {
        app.plug.tried = id.clone();
        servers(app, &id);
    }
}

fn from<'a>(app: &'a App, id: &str) -> Option<&'a Sub> {
    app.subs.iter().find(|s| s.plugin() == Some(id))
}

fn changeable(app: &App) -> impl Iterator<Item = &Sub> {
    app.subs.iter().filter(|s| !s.is_local() && s.plugin().is_none())
}

fn changed(app: &App, id: &str) -> Vec<String> {
    changeable(app).filter(|s| app.settings.sub_plugins.get(&s.id).is_some_and(|p| p == id)).map(|s| s.id.clone()).collect()
}

fn update(app: &mut App, subs: &[String]) {
    for id in subs {
        if let Some(url) = app.sub(id).map(|s| s.url.clone()) {
            app.fetch(&url, Some(id.clone()), false, None);
        }
    }
}

fn servers(app: &mut App, id: &str) {
    if !app.plug.loading.is_empty() {
        return;
    }
    app.plug.loading = id.into();
    let have = from(app, id).map(|s| s.id.clone());
    app.fetch(&format!("{PLUGIN}{id}"), have, false, None);
}

pub fn served(app: &mut App) {
    app.plug.loading.clear();
    app.mark(SETTINGS);
    if app.settings_page == "Plugin" {
        reload(app);
        logs(app);
    }
}

pub fn install(app: &mut App, file: String) {
    reload(app);
    app.plugins("inspect", json!({}), Some(file.clone()), move |app, r| match (failure(&r), r.get("result").and_then(Value::as_object)) {
        (None, Some(p)) => open(app, Install { plugin: p.clone(), file, granted: Vec::new(), note: String::new() }),
        (Some(e), _) if bool_of(&r, "big", false) => app.say(e),
        (e, _) => {
            let why = e.unwrap_or_else(|| t("файл повреждён", "the file is damaged"));
            app.say(t("Не удалось открыть плагин: %1", "Couldn't open plugin: %1").replace("%1", &why));
        }
    });
}

fn show(app: &mut App, id: &str, values: Obj) {
    app.plug.opened = id.into();
    app.plug.values = values;
    app.plug.logs.clear();
    app.plug.tried.clear();
    if app.nav != "settings" {
        app.set_nav("settings");
    }
    app.set_settings_page("Plugin");
    logs(app);
}

fn apply(app: &mut App, op: &'static str, arg: Value) {
    app.plugins(op, arg, None, move |app, r| {
        let e = failure(&r);
        if e.is_none() {
            reload(app);
            let on =
                r.get("result").and_then(Value::as_object).filter(|p| op == "enable" || op == "global" && bool_of(p, "enabled", false));
            if let Some(p) = on {
                let subs = changed(app, &id_of(p));
                update(app, &subs);
            }
            let mine = on.filter(|_| op == "global");
            if let Some(p) = mine.filter(|p| bool_of(manifest(p), "servers", false)) {
                return servers(app, &id_of(p));
            }
        }
        app.say(e.unwrap_or_else(|| t("Изменения применятся при следующем подключении", "Changes will apply on the next connection")));
    });
}

pub fn logs(app: &mut App) {
    let id = app.plug.opened.clone();
    app.plugins("logs", json!({"id": id.clone()}), None, move |app, r| {
        if app.plug.opened == id {
            app.plug.logs = array(r.get("result")).iter().filter_map(Value::as_object).cloned().collect();
            app.mark(SETTINGS);
        }
    });
}

fn local(v: Option<&Value>) -> String {
    match v {
        Some(Value::String(s)) => s.clone(),
        Some(Value::Object(o)) => {
            let (ru, en) = (str_of(o, "ru"), str_of(o, "en"));
            t(if ru.is_empty() { &en } else { &ru }, if en.is_empty() { &ru } else { &en })
        }
        _ => String::new(),
    }
}

fn manifest(p: &Obj) -> &Obj {
    static NONE: std::sync::LazyLock<Obj> = std::sync::LazyLock::new(Obj::new);
    p.get("manifest").and_then(Value::as_object).unwrap_or(&NONE)
}

fn part<'a>(o: &'a Obj, k: &str) -> Option<&'a Obj> {
    o.get(k).and_then(Value::as_object)
}

fn id_of(p: &Obj) -> String {
    str_of(manifest(p), "id")
}

fn picture(m: &Obj) -> &'static str {
    static KNOWN: std::sync::Mutex<std::collections::BTreeMap<String, &'static str>> =
        std::sync::Mutex::new(std::collections::BTreeMap::new());
    let svg = str_of(m, "icon");
    if svg.len() > 32 << 10 || !svg.contains("viewBox=\"0 0 24 24\"") {
        return crate::icons::icon("category");
    }
    let mut known = KNOWN.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(path) = known.get(&svg) {
        return path;
    }
    let path = re!("<path [^>]*?d=\"([^\"]+)\"").captures_iter(&svg).map(|c| c[1].to_string()).collect::<Vec<_>>().join(" ");
    let path: &'static str = if path.is_empty() { crate::icons::icon("category") } else { path.leak() };
    known.insert(svg, path);
    path
}

fn kind(m: &Obj) -> String {
    match (str_of(m, "kind").as_str(), str_of(m, "carries").as_str()) {
        ("tunnel", _) => t("Туннель", "Tunnel"),
        ("transport", "datagram") => t("Транспорт датаграмм", "Datagram transport"),
        ("transport", _) => t("Транспорт", "Transport"),
        _ => t("Протокол", "Protocol"),
    }
}

fn danger(k: &str, m: &Obj) -> (String, String) {
    let mb = part(m, "permissions").map_or(0, |p| long_of(p, "memory_mb"));
    match k {
        "net_any" => (
            t("Любые адреса в интернете", "Any internet address"),
            t(
                "Плагин сможет отправлять данные на любой сервер, не только на свой",
                "The plugin can send data to any server, not only its own",
            ),
        ),
        "net_lan" => (
            t("Локальная сеть", "Local network"),
            t("Доступ к роутеру и устройствам в локальной сети", "Access to the router and devices on the local network"),
        ),
        "memory" => (
            t("Больше памяти: %1 МБ", "More memory: %1 MB").replace("%1", &mb.to_string()),
            t("Может вытеснять другие программы из памяти", "May push other programs out of memory"),
        ),
        "routes" => (
            t("Свои маршруты", "Its own routes"),
            t("Направляет указанные им сети через свой сервер", "Sends the networks it names through its server"),
        ),
        "keepalive" => (t("Работа в простое", "Idle timers"), t("Будит компьютер по таймеру", "Wakes the computer on timers")),
        _ => (k.into(), String::new()),
    }
}

fn asked(p: &Obj) -> Vec<String> {
    strings(p.get(if str_of(p, "installed").is_empty() { "dangerous" } else { "new_dangerous" }))
}

fn rule(f: &Obj) -> String {
    let edge = |k: &str| f.get(k).and_then(Value::as_i64).map(|n| n.to_string());
    match (edge("min"), edge("max")) {
        (Some(a), Some(b)) => t("Число от %1 до %2", "Number from %1 to %2").replace("%1", &a).replace("%2", &b),
        (Some(a), None) => t("Число не меньше %1", "Number, at least %1").replace("%1", &a),
        (None, Some(b)) => t("Число не больше %1", "Number, at most %1").replace("%1", &b),
        _ => t("Только число", "Numbers only"),
    }
}

fn wrong(f: &Obj, now: Option<&Value>) -> bool {
    let edge = |k: &str| f.get(k).and_then(Value::as_i64);
    matches!(str_of(f, "type").as_str(), "int" | "port")
        && now.is_some_and(|v| !v.as_i64().is_some_and(|n| edge("min").is_none_or(|a| n >= a) && edge("max").is_none_or(|b| n <= b)))
}

fn keeps(m: &Obj) -> bool {
    part(m, "permissions").is_some_and(|x| bool_of(x, "storage", false))
}

fn hosts(m: &Obj) -> String {
    part(m, "permissions").map(|x| strings(x.get("hosts")).join(", ")).unwrap_or_default()
}

fn sha(p: &Obj) -> String {
    left(&str_of(p, "sha256"), 16) + "…"
}

fn shown(v: Option<&Value>) -> String {
    match v {
        None | Some(Value::Null) => String::new(),
        Some(Value::String(s)) => s.clone(),
        Some(Value::Array(a)) => a.iter().map(|x| x.as_str().map_or_else(|| x.to_string(), str::to_string)).collect::<Vec<_>>().join(", "),
        Some(v) => v.to_string(),
    }
}

fn typed(kind: &str, text: &str) -> Option<Value> {
    let text = text.trim();
    match kind {
        "list" => Some(text.split(',').map(str::trim).filter(|s| !s.is_empty()).collect()),
        _ if text.is_empty() => None,
        "int" | "port" => Some(text.parse::<i64>().map_or_else(|_| json!(text), |n| json!(n))),
        _ => Some(json!(text)),
    }
}

impl Install {
    fn old(&self) -> String {
        str_of(&self.plugin, "installed")
    }
}

impl Dlg for Install {
    fn head(&self, _: &App) -> Head {
        Head {
            width: 520,
            ..Head::new(if self.old().is_empty() {
                t("Установить плагин", "Install plugin")
            } else {
                t("Обновить плагин", "Update plugin")
            })
        }
    }

    fn rows(&self, _: &App) -> Vec<R> {
        let p = &self.plugin;
        let m = manifest(p);
        let old = self.old();
        let name = format!("{} {}", str_of(m, "name"), str_of(m, "version"));
        let name = if old.is_empty() { name } else { name + &t(" (сейчас %1)", " (installed: %1)").replace("%1", &old) };
        let schemes = strings(m.get("schemes")).iter().map(|s| format!("{s}://")).collect::<Vec<_>>().join(", ");
        let hosts = hosts(m);
        let lines = [
            str_of(m, "author"),
            local(m.get("description")),
            format!("{}: {}", kind(m), strings(m.get("protocols")).join(", ")),
            if schemes.is_empty() { String::new() } else { t("Ссылки: ", "Links: ") + &schemes },
            if hosts.is_empty() { String::new() } else { t("Подключается также к: ", "Also connects to: ") + &hosts },
            if keeps(m) { t("Хранит свои данные: до 1 МБ", "Keeps its own data: up to 1 MB") } else { String::new() },
            format!("{} · SHA-256 {}", fmt::bytes(long_of(p, "size")), sha(p)),
        ];
        let mut out = vec![head(name).on(true), text(lines.into_iter().filter(|l| !l.is_empty()).collect::<Vec<_>>().join("\n"))];
        let same = strings(p.get("conflicts"));
        if !same.is_empty() {
            let say = t(
                "Те же протоколы уже у %1. Новый плагин будет выключен",
                "These protocols are already handled by %1. The new plugin stays off",
            );
            out.push(text(say.replace("%1", &same.join(", "))).tone(WARN));
        }
        let asked = asked(p);
        if !asked.is_empty() {
            out.push(row("head", "danger", t("Опасные разрешения", "Dangerous permissions")));
            out.extend(asked.iter().map(|k| {
                let (title, sub) = danger(k, m);
                switch(format!("grant:{k}"), title, sub, self.granted.contains(k))
            }));
        }
        if !self.note.is_empty() {
            out.push(text(self.note.clone()).tone(BAD));
        }
        out
    }

    fn buttons(&self, _: &App) -> Vec<O> {
        let yes = if self.old().is_empty() {
            t("Установить плагин", "Install plugin")
        } else {
            t("Обновить плагин", "Update plugin")
        };
        vec![cancel(), btn("install", yes, "main")]
    }

    fn act(&mut self, app: &mut App, id: &str, _: &str) -> bool {
        if let Some(k) = id.strip_prefix("grant:") {
            let had = self.granted.len();
            self.granted.retain(|x| x != k);
            if self.granted.len() == had {
                self.granted.push(k.into());
            }
        } else if id == "install" {
            let id = id_of(&self.plugin);
            let old = app.plug.list.iter().find(|x| id_of(x) == id).map(|x| strings(x.get("denied"))).unwrap_or_default();
            let denied: Vec<String> = uniq(old.into_iter().chain(asked(&self.plugin)).filter(|d| !self.granted.contains(d)).collect());
            app.plugins("install", json!({"denied": denied}), Some(self.file.clone()), move |app, r| {
                if let Some(e) = failure(&r) {
                    if let Some(d) = app.dialogs.find::<Install>() {
                        d.note = t("Не удалось установить: ", "Couldn't install: ") + &e;
                        app.mark(DIALOG);
                    }
                    return;
                }
                app.dialogs.close::<Install>();
                app.mark(DIALOG);
                let values = r.get("result").and_then(Value::as_object).and_then(|p| part(p, "global")).cloned().unwrap_or_default();
                show(app, &id, values);
                reload(app);
            });
        }
        true
    }
}

impl Plugins {
    fn current(&self) -> Option<&Obj> {
        self.list.iter().find(|p| !self.opened.is_empty() && id_of(p) == self.opened)
    }

    pub fn title(&self) -> Option<String> {
        self.current().map(|p| format!("{} {}", str_of(manifest(p), "name"), str_of(manifest(p), "version")))
    }

    pub fn list_rows(&self) -> Vec<R> {
        let mut out = vec![text(t(
            "Протоколы и транспорты, которых нет в приложении. Плагин изолирован от системы и подключается только к своему серверу, остальное — по разрешениям.",
            "Protocols and transports the app doesn't ship. A plugin is isolated from the system and only connects to its own server, anything else by permission.",
        ))];
        if !self.ready {
            out.push(row("wait", "", ""));
        } else if self.list.is_empty() {
            out.push(row("empty", "none", t("Плагинов пока нет", "No plugins yet")).icon("tune"));
        }
        out.extend(self.list.iter().map(|p| {
            let m = manifest(p);
            let state = if part(p, "diag").is_some_and(|d| bool_of(d, "resting", false)) {
                t("остановлен после сбоев", "stopped after crashes")
            } else if bool_of(p, "enabled", false) {
                strings(m.get("protocols")).join(", ")
            } else {
                t("выключен", "off")
            };
            nav(format!("open:{}", id_of(p)), format!("{} {}", str_of(m, "name"), str_of(m, "version")), format!("{} · {state}", kind(m)))
                .pic(picture(m))
        }));
        out.push(row("gap", "gf", ""));
        out.push(btns("file", vec![btn("", t("Установить плагин", "Install plugin"), "main")]));
        scoped(out)
    }

    pub fn page(&self, app: &App) -> Vec<R> {
        let Some(p) = self.current() else { return Vec::new() };
        let id = id_of(p);
        let (off, on) = (!bool_of(p, "enabled", false), |s: &Sub| app.settings.sub_plugins.get(&s.id) == Some(&id));
        let subs = if bool_of(manifest(p), "subscriptions", false) {
            changeable(app).map(|s| switch(format!("sub:{}", s.id), s.name(), "", on(s)).off(off)).collect()
        } else {
            Vec::new()
        };
        let mut rows = self.own_rows(p, from(app, &id), subs);
        if app.settings.send_hwid
            && let Some(r) = rows.iter_mut().find(|r| r.id == "set:hwid" && r.sub.is_empty())
        {
            r.sub = t("Как в ryNet", "Same as ryNet");
        }
        scoped(rows)
    }

    fn servers_row(&self, p: &Obj, sub: Option<&Sub>) -> R {
        let on = bool_of(p, "enabled", false);
        let busy = self.loading == id_of(p);
        let title = match sub {
            Some(_) => t("Обновить серверы", "Refresh servers"),
            None => t("Получить серверы", "Get servers"),
        };
        let about = match sub {
            _ if !on => t("Включите плагин, чтобы загрузить серверы", "Turn on the plugin to load servers"),
            Some(s) => {
                let until = if s.expire > 0 { t("закончится ", "expires ") + &fmt::until(s.expire) } else { String::new() };
                [s.title.clone().unwrap_or_default(), until].into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(" · ")
            }
            None => String::new(),
        };
        let end = if busy { opt("", "").kind("busy") } else { item("", "refresh", title.clone()) };
        nav("servers", title, about).off(!on || busy).opts(vec![end])
    }

    fn value<'a>(&'a self, f: &'a Obj) -> Option<&'a Value> {
        self.values.get(&str_of(f, "key")).or_else(|| f.get("default")).filter(|v| !v.is_null())
    }

    fn wanted(&self, m: &Obj, f: &Obj) -> bool {
        let Some(rule) = part(f, "show_if") else { return true };
        let key = str_of(rule, "key");
        let now = array(m.get("global")).iter().filter_map(Value::as_object).find(|x| str_of(x, "key") == key).and_then(|x| self.value(x));
        match rule.get("equals") {
            None | Some(Value::Null) => now.is_some_and(|v| v.as_bool().unwrap_or_else(|| !shown(Some(v)).is_empty())),
            Some(Value::Bool(want)) => now.and_then(Value::as_bool).unwrap_or(false) == *want,
            want => shown(now) == shown(want),
        }
    }

    fn setting(&self, f: &Obj, saved: &[String]) -> R {
        let (key, kind) = (str_of(f, "key"), str_of(f, "type"));
        let id = format!("set:{key}");
        let label = Some(local(f.get("label"))).filter(|l| !l.is_empty()).unwrap_or_else(|| key.clone());
        let help = local(f.get("help"));
        let now = self.value(f);
        let (min, max) = (f.get("min").and_then(Value::as_i64), f.get("max").and_then(Value::as_i64));
        match kind.as_str() {
            "section" => return head(label),
            "bool" => return switch(id, label, help, now.and_then(Value::as_bool).unwrap_or(false)),
            "choice" | "chips" => {
                let name = |c: &Obj| Some(local(c.get("label"))).filter(|l| !l.is_empty()).unwrap_or_else(|| str_of(c, "value"));
                let list: Vec<(String, String)> =
                    array(f.get("choices")).iter().filter_map(Value::as_object).map(|c| (str_of(c, "value"), name(c))).collect();
                let look = if kind == "chips" && list.len() < 5 { "seg" } else { "pick" };
                let row = choice(look, id, label, &list, &shown(now)).sub(help);
                return if look == "seg" { row.nest() } else { row };
            }
            _ => {}
        }
        if let ("int", Some(min), Some(max)) = (kind.as_str(), min, max)
            && (1..=100).contains(&(max - min))
        {
            let list: Vec<(i64, String)> = (min..=max).map(|n| (n, n.to_string())).collect();
            return choice("steps", id, label, &list, &now.and_then(Value::as_i64).unwrap_or(min)).sub(help).nest();
        }
        let list = if kind == "list" { t("Через запятую", "Comma separated") } else { String::new() };
        let must = if bool_of(f, "required", false) { t("Обязательно", "Required") } else { String::new() };
        let help = [help.trim().trim_end_matches('.'), &list, &must].into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(". ");
        let hint = if saved.contains(&key) { t("Сохранено", "Saved") } else { local(f.get("placeholder")) };
        let row = field(id, hint, shown(now)).title(label).note(help, 0);
        let row = if wrong(f, now) { row.error(rule(f)) } else { row };
        if kind == "secret" { R { kind: "secret", ..row } } else { row }
    }

    fn own_rows(&self, p: &Obj, sub: Option<&Sub>, subs: Vec<R>) -> Vec<R> {
        let m = manifest(p);
        let denied = strings(p.get("denied"));
        let mut out =
            vec![switch("enable", t("Использовать плагин", "Use plugin"), local(m.get("description")), bool_of(p, "enabled", false))];
        out.extend(strings(p.get("dangerous")).iter().map(|k| {
            let (title, sub) = danger(k, m);
            switch(format!("deny:{k}"), title, sub, !denied.contains(k))
        }));
        let fields: Vec<&Obj> = array(m.get("global")).iter().filter_map(Value::as_object).filter(|f| self.wanted(m, f)).collect();
        let saved = strings(p.get("secrets"));
        let (rare, main): (Vec<&Obj>, Vec<&Obj>) = fields.iter().partition(|f| bool_of(f, "advanced", false));
        for (part, name) in [(main, t("Настройки", "Settings")), (rare, t("Дополнительно", "Advanced"))] {
            if part.first().is_some_and(|f| str_of(f, "type") != "section") {
                out.push(row("head", "tune", name));
            }
            out.extend(part.into_iter().map(|f| self.setting(f, &saved)));
        }
        if !fields.is_empty() {
            out.push(row("gap", "gs", ""));
            out.push(btns("save", vec![btn("", t("Сохранить настройки", "Save settings"), "soft")]));
        }
        if bool_of(m, "servers", false) {
            out.push(row("head", "servers", t("Серверы", "Servers")));
            out.push(self.servers_row(p, sub));
        }
        if !subs.is_empty() {
            out.push(row("head", "subs", t("Изменять подписки", "Change subscriptions")));
            out.extend(subs);
        }
        let empty = Obj::new();
        let diag = part(p, "diag").unwrap_or(&empty);
        if bool_of(diag, "resting", false) {
            let say = t("Остановлен после сбоев. Включится сам через минуту", "Stopped after crashes. Turns back on in a minute");
            out.insert(1, text(say).tone(WARN));
        }
        let fact = |name: String, k: &str| opt("", name).sub(long_of(diag, k).to_string());
        out.push(row("head", "work", t("Работа", "Activity")));
        out.push(row("facts", "work", "").opts(vec![
            fact(t("Соединения", "Connections"), "connections"),
            fact(t("Сбои", "Failures"), "failures"),
            fact(t("Падения", "Crashes"), "traps"),
        ]));
        let error = str_of(diag, "last_error");
        if !error.is_empty() {
            out.push(text(error).tone(BAD));
        }
        out.push(row("head", "log", t("Логи", "Logs")));
        let lines: Vec<String> = self
            .logs
            .iter()
            .rev()
            .take(60)
            .map(|l| {
                let (_, _, _, h, min, s) = local_time(long_of(l, "time") / 1000);
                let level = ["", "E", "W", "I", "D"].get(long_of(l, "level") as usize).copied().unwrap_or_default();
                format!("{h:02}:{min:02}:{s:02} {level} {}", str_of(l, "message"))
            })
            .collect();
        out.push(if lines.is_empty() {
            text(t("Логов пока нет", "No logs yet"))
        } else {
            row("code", "lines", "").value(lines.join("\n"))
        });
        out.push(row("head", "about", t("Подробности", "Details")));
        let mut facts = Vec::new();
        if !hosts(m).is_empty() {
            facts.push(opt("", t("Подключается к", "Connects to")).sub(hosts(m)));
        }
        if keeps(m) {
            facts.push(opt("", t("Хранит свои данные", "Keeps its own data")).sub(t("До 1 МБ", "Up to 1 MB")));
        }
        if !facts.is_empty() {
            out.push(row("facts", "about", "").opts(facts));
            out.push(row("gap", "ga", ""));
        }
        let site = str_of(m, "homepage");
        if !site.is_empty() {
            out.push(nav("site", t("Сайт", "Website"), site));
        }
        let copy = || vec![item("", "content_copy", t("Скопировать", "Copy"))];
        out.push(nav("id", "ID", id_of(p)).opts(copy()));
        out.push(nav("sha", "SHA-256", format!("{} · {}", sha(p), fmt::bytes(long_of(p, "size")))).opts(copy()));
        out.push(row("gap", "gb", ""));
        out.push(btns(
            "do",
            vec![
                btn("clear", t("Очистить логи", "Clear logs"), "flat").off(lines.is_empty()),
                btn("remove", t("Удалить плагин", "Remove plugin"), "bad"),
            ],
        ));
        out
    }
}

fn scoped(rows: Vec<R>) -> Vec<R> {
    let own = |r: R| if r.id.is_empty() { r } else { R { id: format!("plug:{}", r.id), ..r } };
    rows.into_iter().map(own).collect()
}

pub fn act(app: &mut App, id: &str, v: &str) {
    let mine = app.plug.opened.clone();
    if let Some(open) = id.strip_prefix("open:") {
        let values = app.plug.list.iter().find(|p| id_of(p) == open).and_then(|p| part(p, "global")).cloned().unwrap_or_default();
        show(app, open, values);
    } else if let Some(k) = id.strip_prefix("deny:") {
        let mut denied = app.plug.current().map(|p| strings(p.get("denied"))).unwrap_or_default();
        if v == "1" {
            denied.retain(|x| x != k)
        } else {
            denied.push(k.into())
        }
        apply(app, "deny", json!({"id": mine, "denied": denied}));
    } else if let Some(sub) = id.strip_prefix("sub:") {
        let mut next = app.settings.clone();
        if v == "1" {
            next.sub_plugins.insert(sub.into(), mine);
        } else {
            next.sub_plugins.remove(sub);
        }
        app.change_settings(next);
        update(app, &[sub.into()]);
    } else if let Some(k) = id.strip_prefix("set:") {
        let fields = app.plug.current().map(|p| array(manifest(p).get("global")).to_vec()).unwrap_or_default();
        let kind =
            fields.iter().filter_map(Value::as_object).find(|f| str_of(f, "key") == k).map(|f| str_of(f, "type")).unwrap_or_default();
        let value = if kind == "bool" { Some(json!(v == "1")) } else { typed(&kind, v) };
        match value {
            Some(v) => app.plug.values.insert(k.into(), v),
            None => app.plug.values.remove(k),
        };
    } else {
        match id {
            "enable" => apply(app, "enable", json!({"id": mine, "on": v == "1"})),
            "servers" => servers(app, &mine),
            "site" => {
                let link = app.plug.current().map(|p| str_of(manifest(p), "homepage")).unwrap_or_default();
                if crate::backup::valid_link(&link) {
                    crate::platform::open(&link);
                }
            }
            "id" => app.copy_said(&mine),
            "sha" => {
                let sum = app.plug.current().map(|p| str_of(p, "sha256")).unwrap_or_default();
                app.copy_said(&sum);
            }
            "save" => {
                let fields = app.plug.current().map(|p| array(manifest(p).get("global")).to_vec()).unwrap_or_default();
                if let Some(f) = fields.iter().filter_map(Value::as_object).find(|f| wrong(f, app.plug.value(f))) {
                    app.say(format!("{}: {}", local(f.get("label")), rule(f).to_lowercase()));
                    return;
                }
                let values = app.plug.values.clone();
                apply(app, "global", json!({"id": mine, "values": values}));
            }
            "do" if v == "clear" => {
                let ask = Confirm::new(
                    t("Очистить логи?", "Clear logs?"),
                    t("Все записи этого плагина будут удалены.", "All log entries of this plugin will be deleted."),
                    t("Очистить логи", "Clear logs"),
                    move |app| {
                        app.plug.logs.clear();
                        app.plugins("clear_logs", json!({"id": mine}), None, |_, _| {});
                        app.mark(SETTINGS);
                    },
                );
                confirm(app, ask.bad());
            }
            "do" => {
                let empty = Obj::new();
                let m = app.plug.current().map_or(&empty, manifest);
                let name = str_of(m, "name");
                let text = match (bool_of(m, "servers", false), array(m.get("protocols")).is_empty()) {
                    (false, true) => t("Подписки, которые он менял, станут прежними", "Subscriptions it changed will go back to normal"),
                    (true, false) => t(
                        "Его серверы пропадут из списка, а другие серверы с этим протоколом перестанут подключаться",
                        "Its servers will disappear from the list, and other servers with this protocol will stop connecting",
                    ),
                    (true, true) => t("Его серверы пропадут из списка", "Its servers will disappear from the list"),
                    _ => t("Серверы с этим протоколом перестанут подключаться", "Servers with this protocol will stop connecting"),
                };
                let ask = Confirm::new(
                    t("Удалить «%1»?", "Remove “%1”?").replace("%1", &name),
                    text,
                    t("Удалить плагин", "Remove plugin"),
                    move |app| {
                        app.plugins("remove", json!({"id": mine.clone()}), None, move |app, r| {
                            let e = failure(&r);
                            if e.is_none()
                                && let Some(sub) = from(app, &mine).map(|s| s.id.clone())
                            {
                                app.remove(&sub);
                            }
                            if e.is_none() {
                                let subs = changed(app, &mine);
                                let mut next = app.settings.clone();
                                next.sub_plugins.retain(|_, p| *p != mine);
                                app.change_settings(next);
                                update(app, &subs);
                            }
                            match e {
                                Some(e) => app.say(e),
                                None if app.settings_page == "Plugin" => app.set_settings_page("Plugins"),
                                None => {}
                            }
                            reload(app);
                        });
                    },
                );
                confirm(app, ask.delete());
            }
            "file" => {
                let ask = filepick::Ask { save: false, name: String::new(), title: t("Плагин ryNet", "ryNet plugin"), ext: "rnp" };
                filepick::pick(ask, |app, file| {
                    if !file.is_empty() {
                        install(app, file);
                    }
                });
            }
            _ => {}
        }
    }
    app.mark(SETTINGS);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn values() {
        assert_eq!(typed("int", " 5 "), Some(json!(5)));
        assert_eq!(typed("text", " "), None);
        assert_eq!(typed("list", "a, b,"), Some(json!(["a", "b"])));
        assert_eq!(shown(Some(&json!(["a", "b"]))), "a, b");
    }

    #[test]
    fn settings() {
        let m = json!({"id": "x", "global": [
            {"key": "mask", "type": "chips", "default": "on", "choices": [{"value": "off", "label": "Нет"}, {"value": "on"}]},
            {"key": "count", "type": "int", "min": 1, "max": 5, "default": 3, "show_if": {"key": "mask", "equals": "on"}},
            {"key": "code", "type": "secret", "advanced": true},
            {"key": "extra", "type": "text", "show_if": {"key": "code"}},
        ]});
        let p = json!({"manifest": m, "secrets": ["code"]});
        let mut d = Plugins::default();
        let look = |d: &Plugins| {
            d.own_rows(p.as_object().unwrap(), None, Vec::new())
                .into_iter()
                .filter(|r| r.id.starts_with("set:"))
                .map(|r| (r.kind, r.id, r.at))
                .collect::<Vec<_>>()
        };
        assert_eq!(look(&d), [("seg", "set:mask".to_string(), 1), ("steps", "set:count".into(), 2), ("secret", "set:code".into(), 0)]);
        d.values.insert("mask".into(), json!("off"));
        d.values.insert("code".into(), json!("1"));
        assert_eq!(look(&d), [("seg", "set:mask".to_string(), 0), ("field", "set:extra".into(), 0), ("secret", "set:code".into(), 0)]);
    }
}
