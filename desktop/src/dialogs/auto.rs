use std::collections::{HashMap, HashSet};

use serde_json::{Value, json};

use super::*;
use crate::autopick::{Candidate, each_server};
use crate::model::{Server, by_remarks};
use crate::pages::toggled;
use crate::rules::new_id;
use crate::services::{self, MAX, READY, Service};
use crate::{fmt, rt, store};

pub struct Why;

pub fn why(app: &mut App) {
    open(app, Why);
}

fn reason(app: &App, c: &Candidate) -> String {
    let a = &app.auto_info;
    let s = &app.settings;
    let fastest = a.candidates.iter().map(|x| x.ms).filter(|ms| *ms >= 0).min().unwrap_or(-1);
    let margin = crate::auto::threshold(c.ms, s.auto_margin);
    if c.ms < 0 {
        t("Ни один сервер не ответил", "No server responded")
    } else if a.mode == "whitelist" {
        t("Для белых списков", "For whitelists")
    } else if c.ms <= fastest {
        t("Ответил быстрее всех", "The fastest to respond")
    } else if s.auto_pins && s.pinned(Some(&c.sub)).contains(&c.profile) {
        t("Закреплён, поэтому получил приоритет", "Pinned, so it got priority")
    } else if c.ms - fastest <= margin {
        t("Разница с самым быстрым не больше %1 мс", "Within %1 ms of the fastest").replace("%1", &margin.to_string())
    } else if !s.auto_speed {
        t("Лучший по пингу", "Best by ping")
    } else {
        t("Лучший по пингу и скорости", "The best by ping and speed")
    }
}

impl Dlg for Why {
    fn head(&self, _: &App) -> Head {
        Head { width: 480, ..Head::new(t("Почему этот сервер", "Why this server")) }
    }

    fn rows(&self, app: &App) -> Vec<R> {
        let a = &app.auto_info;
        let net = [t("Сеть", "Network"), a.network.clone()].into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(" · ");
        let mode = match a.mode.as_str() {
            "whitelist" => t("Белые списки", "Whitelists"),
            "offline" => t("Нет доступа", "No access"),
            _ => t("Обычный интернет", "Open internet"),
        };
        let chosen = a.chosen.clone().unwrap_or_else(|| (app.current_id(), app.profile()));
        let candidate = |id: String, c: &Candidate, about: String| {
            let ok = c.ms >= 0;
            let ms = if ok { t("%1 мс", "%1 ms").replace("%1", &c.ms.to_string()) } else { t("Недоступен", "Unreachable") };
            let name = if c.name.is_empty() { &c.profile } else { &c.name };
            row("entry", id, name.clone()).sub(about).flag(c.flag.clone()).value(ms).tone(if ok { OK } else { BAD })
        };
        let mut out = Vec::new();
        let best = a.candidates.iter().position(|c| c.sub == chosen.0 && c.profile == chosen.1);
        if let Some(c) = best.map(|i| &a.candidates[i]) {
            out.push(head(t("Выбран", "Selected")).on(true));
            out.push(candidate("best".into(), c, reason(app, c)));
        }
        if a.candidates.len() > best.iter().len() {
            let mut title = t("Кандидаты", "Candidates");
            if a.total > 0 {
                let left = [a.candidates.len() - best.iter().len(), a.total as usize - best.iter().len()];
                title += &t(" · %1 из %2", " · %1 of %2").replace("%1", &left[0].to_string()).replace("%2", &left[1].to_string());
            }
            out.push(row("head", "found", title).on(out.is_empty()));
        }
        out.extend(a.candidates.iter().enumerate().filter(|(i, _)| Some(*i) != best).map(|(i, c)| {
            let learned = if c.learned { t("Для белых списков", "For whitelists") } else { String::new() };
            let sub = [c.sub_title.clone(), learned].into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(" · ");
            candidate(format!("pick:{i}"), c, sub).on(true)
        }));
        out.push(row("head", "net", net).on(out.is_empty()));
        if a.at > 0 {
            let tone = if a.mode == "offline" {
                BAD
            } else if a.mode == "whitelist" {
                WARN
            } else {
                OK
            };
            out.push(row("entry", "mode", t("Доступ", "Access")).sub(crate::autopick::checked_ago(a)).value(mode).tone(tone));
        } else if a.probes.is_empty() {
            out.push(text(t("Проверка ещё не запускалась", "Not checked yet")).on(true));
        }
        out.extend(a.probes.iter().map(|(host, ms, _)| {
            let ok = *ms >= 0;
            let say =
                if ok { t("%1 мс", "%1 ms").replace("%1", &ms.to_string()) } else { t("Не открывается", "Doesn't open") };
            row("entry", format!("probe:{host}"), host.clone()).sub(t("Напрямую", "Directly")).value(say).tone(if ok { OK } else { BAD })
        }));
        out
    }

    fn buttons(&self, app: &App) -> Vec<O> {
        let running = app.auto_info.running;
        let check = if running { t("Проверка…", "Checking…") } else { t("Проверить сейчас", "Check now") };
        vec![
            btn("tune", t("Настроить автовыбор", "Auto select settings"), "flat"),
            btn("close", t("Закрыть", "Close"), "soft"),
            btn("check", check, "main").off(running),
        ]
    }

    fn act(&mut self, app: &mut App, id: &str, _: &str) -> bool {
        match id {
            "tune" => {
                app.set_nav("settings");
                crate::acts::section(app, "Auto");
                return false;
            }
            "check" => app.auto_check(),
            _ => {
                let found = id.strip_prefix("pick:").and_then(|i| i.parse::<usize>().ok());
                let Some(c) = found.and_then(|i| app.auto_info.candidates.get(i).cloned()) else { return true };
                app.auto_choose(&c.sub, &c.profile, false);
                return false;
            }
        }
        true
    }
}

pub struct AutoList {
    whitelist: bool,
    ready: bool,
    passed: Vec<String>,
    open: HashSet<String>,
    near: Vec<String>,
    far: Vec<String>,
    unfolded: bool,
}

const COUNTRIES_NEAR: usize = 3;

pub fn auto_list(app: &mut App, whitelist: bool) {
    let passed = app.auto_passed();
    open(app, AutoList { whitelist, ready: false, passed, open: HashSet::new(), near: Vec::new(), far: Vec::new(), unfolded: false });
    app.load_auto_servers(|app, groups, transports| {
        let all = groups.values().flat_map(|l| each_server(l)).map(|x| fmt::country_of(&x.flag).to_uppercase()).filter(|c| !c.is_empty());
        let (near, far) = split_countries(all.collect(), &app.settings.auto_skip_countries);
        app.auto_groups = groups;
        app.auto_transports = transports;
        if let Some(d) = app.dialogs.find::<AutoList>() {
            (d.ready, d.near, d.far) = (true, near, far);
        }
        app.mark(DIALOG | crate::app::AUTO);
    });
}

fn split_countries(servers: Vec<String>, picked: &[String]) -> (Vec<String>, Vec<String>) {
    let mut count: HashMap<String, usize> = picked.iter().map(|c| (c.clone(), 0)).collect();
    for c in servers {
        *count.entry(c).or_default() += 1;
    }
    let mut near: Vec<String> = count.keys().cloned().collect();
    near.sort_by_cached_key(|c| (!picked.contains(c), std::cmp::Reverse(count[c]), fmt::country_name(c)));
    let take = picked.len().max(COUNTRIES_NEAR);
    let mut far = if near.len() > take + 1 { near.split_off(take) } else { Vec::new() };
    far.sort_by_cached_key(|c| fmt::country_name(c));
    (near, far)
}

fn key(sub: &str, x: &Server) -> String {
    format!("one:{sub}\u{1}{}", x.remarks)
}

impl AutoList {
    fn on(&self, app: &App, sub: &str, x: &Server) -> bool {
        let s = &app.settings;
        let (subs, servers) = if self.whitelist { (&s.auto_wl_subs, &s.auto_wl) } else { (&s.auto_skip_subs, &s.auto_skip) };
        subs.iter().any(|x| x == sub) || servers.get(sub).is_some_and(|l| l.contains(&x.remarks)) || self.fixed(app, x)
    }

    fn fixed(&self, app: &App, x: &Server) -> bool {
        !self.whitelist && app.settings.auto_skips(x)
    }

    fn whole(&self, app: &App, sub: &str) -> bool {
        let s = &app.settings;
        let subs = if self.whitelist { &s.auto_wl_subs } else { &s.auto_skip_subs };
        let mut all = each_server(app.auto_groups.get(sub).map(Vec::as_slice).unwrap_or_default()).peekable();
        subs.iter().any(|x| x == sub) || (all.peek().is_some() && all.all(|x| self.on(app, sub, x)))
    }

    fn server(&self, app: &App, sub: &str, x: &Server) -> R {
        let passes = !self.whitelist && self.passed.contains(&crate::auto::sig(x));
        let note = if passes { t("Для белых списков", "For whitelists") } else { String::new() };
        let on = |x: &Server| self.on(app, sub, x);
        let marked = x.members.iter().filter(|m| on(m)).count();
        let value = match (x.members.len(), marked) {
            (0, _) => String::new(),
            (n, m) if m == 0 || m == n => plural(n as i64, "сервер", "сервера", "серверов", "server"),
            (n, m) => t("%1 из %2", "%1 of %2").replace("%1", &m.to_string()).replace("%2", &n.to_string()),
        };
        let each = each_server(std::slice::from_ref(x));
        let id = key(sub, x);
        let more = (!x.members.is_empty()).then(|| {
            let shown = self.open.contains(&id);
            let say =
                if shown { t("Скрыть серверы", "Hide servers") } else { t("Показать серверы", "Show servers") };
            opt("open", say).icon(if shown { "expand_less" } else { "expand_more" })
        });
        row("check", id, x.name.clone())
            .opts(more.into_iter().collect())
            .sub(note)
            .flag(x.flag.clone())
            .value(value)
            .on(each_server(std::slice::from_ref(x)).all(on))
            .off(each.into_iter().all(|m| self.fixed(app, m)))
    }

    fn countries(&self, app: &App) -> Vec<O> {
        let picked = &app.settings.auto_skip_countries;
        let chip = |c: &String| opt(c.as_str(), fmt::country_name(c)).on(picked.contains(c));
        let mut out: Vec<O> = self.near.iter().map(chip).collect();
        if !self.far.is_empty() {
            let glyph = if self.unfolded { "expand_less" } else { "expand_more" };
            let more = t("Ещё %1", "%1 more").replace("%1", &self.far.len().to_string());
            out.push(item("", glyph, more).on(self.far.iter().any(|c| picked.contains(c))));
        }
        if self.unfolded {
            out.extend(self.far.iter().map(chip));
        }
        out
    }
}

impl Dlg for AutoList {
    fn head(&self, _: &App) -> Head {
        Head {
            tall: true,
            width: 480,
            ..Head::new(if self.whitelist {
                t("Для белых списков", "For whitelists")
            } else {
                t("Исключённые серверы", "Excluded servers")
            })
        }
    }

    fn rows(&self, app: &App) -> Vec<R> {
        let mut out = Vec::new();
        if self.whitelist {
            out.push(text(t(
                "Когда сеть пускает только по белым спискам, автовыбор сначала проверяет отмеченные серверы.",
                "When the network only lets whitelisted traffic through, auto select tries the marked servers first.",
            )));
        }
        if !self.ready {
            out.push(row("wait", "", ""));
            return out;
        }
        if !self.whitelist {
            let countries = self.countries(app);
            if !countries.is_empty() {
                out.push(row("head", "countries", t("По стране", "By country")).on(true));
                out.push(chips("country", countries));
            }
            out.push(row("head", "names", t("По названию", "By name")));
            out.push(field("names", t("Например: тест, игровой", "For example: test, gaming"), app.settings.auto_skip_names.clone()));
        }
        for s in &app.subs {
            let Some(list) = app.auto_groups.get(&s.id).filter(|l| !l.is_empty()) else { continue };
            out.push(row("head", format!("h:{}", s.id), s.name()));
            out.push(row("switch", format!("sub:{}", s.id), t("Вся подписка", "Whole subscription")).on(self.whole(app, &s.id)));
            for x in list {
                out.push(self.server(app, &s.id, x));
                if self.open.contains(&key(&s.id, x)) {
                    out.extend(x.members.iter().map(|m| self.server(app, &s.id, m)));
                }
            }
        }
        out
    }

    fn buttons(&self, _: &App) -> Vec<O> {
        vec![btn("close", t("Готово", "Done"), "main")]
    }

    fn act(&mut self, app: &mut App, id: &str, v: &str) -> bool {
        if v == "open" && id.starts_with("one:") {
            if !self.open.remove(id) {
                self.open.insert(id.into());
            }
        } else if id == "country" && v.is_empty() {
            self.unfolded = !self.unfolded;
        } else if id == "country" {
            let mut next = app.settings.clone();
            next.auto_skip_countries = toggled(&next.auto_skip_countries, v);
            app.change_settings(next);
            app.mark(crate::app::AUTO);
        } else if id == "names" {
            let mut next = app.settings.clone();
            next.auto_skip_names = v.into();
            app.change_settings(next);
            app.mark(crate::app::AUTO);
        } else if let Some(sub) = id.strip_prefix("sub:") {
            let on = !self.whole(app, sub);
            app.auto_mark_sub(sub, self.whitelist, on);
        } else if let Some((sub, remarks)) = id.strip_prefix("one:").and_then(|x| x.split_once('\u{1}')) {
            let list = app.auto_groups.get(sub).map(Vec::as_slice).unwrap_or_default();
            let Some(x) = by_remarks(list, remarks) else { return true };
            let free: Vec<&Server> = each_server(std::slice::from_ref(x)).filter(|m| !self.fixed(app, m)).collect();
            let on = free.iter().any(|m| !self.on(app, sub, m));
            let names: Vec<String> = free.iter().map(|m| m.remarks.clone()).collect();
            app.auto_mark_servers(sub, &names, self.whitelist, on);
        }
        true
    }
}

pub struct Check {
    sub: String,
    remarks: String,
    name: String,
    busy: bool,
    found: HashMap<String, String>,
}

pub fn services(app: &mut App, sub: &str, remarks: &str) {
    let Some(name) = by_remarks(app.servers_in(sub), remarks).map(|s| s.name.clone()) else { return };
    open(app, Check { sub: sub.into(), remarks: remarks.into(), name, busy: true, found: HashMap::new() });
    run(app, sub, remarks);
}

fn run(app: &mut App, sub: &str, remarks: &str) {
    let asked = remarks.to_string();
    app.check_services(sub, remarks, move |app, r| {
        if let Some(d) = app.dialogs.find::<Check>().filter(|d| d.remarks == asked) {
            d.busy = false;
            d.found = r.into_iter().map(|(k, v)| (k, v.as_str().unwrap_or_default().to_string())).collect();
            app.mark(DIALOG);
        }
    });
}

impl Dlg for Check {
    fn head(&self, _: &App) -> Head {
        Head { width: 400, busy: self.busy, ..Head::new(self.name.clone()) }
    }

    fn rows(&self, app: &App) -> Vec<R> {
        let list = &app.settings.services;
        if list.is_empty() {
            return vec![text(t("Сервисов пока нет", "No services yet"))];
        }
        list.iter()
            .map(|s| {
                let (say, tone) = match self.found.get(&s.key).map(String::as_str) {
                    _ if self.busy => ("…".to_string(), 0),
                    found => access(found, false),
                };
                row("entry", format!("s:{}", s.key), s.title()).value(say).tone(tone)
            })
            .collect()
    }

    fn buttons(&self, _: &App) -> Vec<O> {
        vec![
            btn("list", t("Изменить список", "Edit list"), "flat"),
            btn("close", t("Закрыть", "Close"), "soft"),
            btn("again", t("Проверить ещё раз", "Check again"), "main").off(self.busy),
        ]
    }

    fn act(&mut self, app: &mut App, id: &str, _: &str) -> bool {
        match id {
            "list" => services_edit(app),
            "again" => {
                self.busy = true;
                let (sub, remarks) = (self.sub.clone(), self.remarks.clone());
                rt::later(0, move |app| run(app, &sub, &remarks));
            }
            _ => {}
        }
        true
    }
}

const AT_ONCE: usize = 4;

pub struct CheckAll {
    sub: String,
    servers: Vec<Server>,
    round: u32,
    left: Vec<String>,
    busy: HashSet<String>,
    total: usize,
    found: HashMap<String, HashMap<String, String>>,
    open: HashSet<String>,
}

pub fn services_all(app: &mut App, sub: &str) {
    let sub = sub.to_string();
    app.servers_of(&sub.clone(), move |app, list| {
        let mut d = CheckAll {
            sub,
            servers: each_server(&list).filter(|s| s.usable()).cloned().collect(),
            round: 0,
            left: Vec::new(),
            busy: HashSet::new(),
            total: 0,
            found: HashMap::new(),
            open: HashSet::new(),
        };
        d.start();
        open(app, d);
    });
}

fn next_check(app: &mut App) {
    loop {
        let Some(d) = app.dialogs.find::<CheckAll>().filter(|d| d.busy.len() < AT_ONCE && !d.left.is_empty()) else { return };
        let remarks = d.left.remove(0);
        d.busy.insert(remarks.clone());
        let (sub, round) = (d.sub.clone(), d.round);
        let asked = remarks.clone();
        app.check_services(&sub.clone(), &remarks, move |app, r| {
            let Some(d) = app.dialogs.find::<CheckAll>().filter(|d| d.sub == sub && d.round == round) else { return };
            d.busy.remove(&asked);
            d.found.insert(asked, r.into_iter().map(|(k, v)| (k, v.as_str().unwrap_or_default().to_string())).collect());
            app.mark(DIALOG);
            next_check(app);
        });
    }
}

fn opened(list: &[Service], found: &HashMap<String, String>) -> Option<usize> {
    let is = |s: &Service, what: &str| found.get(&s.key).is_some_and(|v| v == what);
    let alive = list.iter().any(|s| is(s, "ok") || is(s, "blocked"));
    alive.then(|| list.iter().filter(|s| is(s, "ok")).count())
}

impl CheckAll {
    fn start(&mut self) {
        self.round += 1;
        self.busy.clear();
        self.left = self.servers.iter().map(|s| s.remarks.clone()).collect();
        self.total = self.left.len();
        rt::later(0, next_check);
    }

    fn waits(&self, remarks: &str) -> bool {
        self.busy.contains(remarks) || self.left.iter().any(|x| x == remarks)
    }
}

impl Dlg for CheckAll {
    fn head(&self, _: &App) -> Head {
        let left = self.left.len() + self.busy.len();
        let done = t("Проверено %1 из %2", "%1 of %2 checked")
            .replace("%1", &(self.total - left).to_string())
            .replace("%2", &self.total.to_string());
        Head {
            tall: true,
            width: 548,
            busy: left > 0,
            sub: if left > 0 { done } else { String::new() },
            ..Head::new(t("Сервисы", "Services"))
        }
    }

    fn rows(&self, app: &App) -> Vec<R> {
        let list = &app.settings.services;
        if list.is_empty() {
            return vec![text(t("Сервисов пока нет", "No services yet"))];
        }
        let place = |s: &Server| match self.found.get(&s.remarks).map(|f| opened(list, f)) {
            Some(Some(n)) => n as i64,
            _ if self.waits(&s.remarks) => -1,
            _ => -2,
        };
        let mut all: Vec<(i64, &Server)> = self.servers.iter().map(|s| (place(s), s)).collect();
        all.sort_by_key(|(n, _)| -n);
        let mut out = Vec::new();
        for (n, s) in all {
            let shown = n >= 0 && self.open.contains(&s.remarks);
            let say = match n {
                -1 => String::new(),
                -2 => t("Не отвечает", "No response"),
                n => t("%1 из %2", "%1 of %2").replace("%1", &n.to_string()).replace("%2", &list.len().to_string()),
            };
            let end = if self.busy.contains(&s.remarks) {
                opt("", "").kind("busy")
            } else if n < 0 {
                opt("", "").kind("hold")
            } else {
                let tip = if shown {
                    t("Скрыть сервисы", "Hide services")
                } else {
                    t("Показать сервисы", "Show services")
                };
                opt("open", tip).icon(if shown { "expand_less" } else { "expand_more" })
            };
            let line = row("entry", format!("one:{}", s.remarks), s.name.clone()).flag(s.flag.clone()).value(say).opts(vec![end]).on(true);
            out.push(if s.flag.is_empty() { line.icon("language") } else { line });
            if shown {
                let found = &self.found[&s.remarks];
                out.extend(list.iter().map(|x| {
                    let (say, tone) = access(found.get(&x.key).map(String::as_str), true);
                    row("entry", format!("s:{}:{}", s.remarks, x.key), x.title()).value(say).tone(tone).nest()
                }));
            }
        }
        out
    }

    fn buttons(&self, _: &App) -> Vec<O> {
        vec![
            btn("list", t("Изменить список", "Edit list"), "flat"),
            btn("close", t("Закрыть", "Close"), "soft"),
            btn("again", t("Проверить ещё раз", "Check again"), "main").off(!self.busy.is_empty() || !self.left.is_empty()),
        ]
    }

    fn act(&mut self, app: &mut App, id: &str, v: &str) -> bool {
        match (id, id.strip_prefix("one:")) {
            ("list", _) => services_edit(app),
            ("again", _) => self.start(),
            (_, Some(remarks)) if v == "open" => {
                if !self.open.remove(remarks) {
                    self.open.insert(remarks.into());
                }
            }
            (_, Some(remarks)) => {
                app.choose(&self.sub, remarks);
                return false;
            }
            _ => {}
        }
        true
    }
}

fn access(found: Option<&str>, alive: bool) -> (String, i32) {
    match found {
        Some("ok") => (t("Доступен", "Available"), OK),
        Some("blocked") => (t("Недоступен", "Unavailable"), BAD),
        Some("silent") if alive => (t("Недоступен", "Unavailable"), BAD),
        _ => (t("Не отвечает", "No response"), WARN),
    }
}

#[derive(Default)]
pub struct Services {
    own: bool,
    key: String,
    address: String,
    name: String,
    deny: String,
}

pub fn services_edit(app: &mut App) {
    open(app, Services::default());
}

impl Services {
    fn save(app: &mut App, list: &[Service]) {
        app.set("services", services::to_json(list), false);
    }
}

impl Dlg for Services {
    fn head(&self, _: &App) -> Head {
        Head::new(if !self.own {
            t("Сервисы", "Services")
        } else if self.key.is_empty() {
            t("Свой сервис", "Custom service")
        } else {
            t("Редактировать сервис", "Edit service")
        })
    }

    fn rows(&self, app: &App) -> Vec<R> {
        if self.own {
            let url = services::address(&self.address);
            let wrong = if self.address.trim().is_empty() || url.is_some() {
                String::new()
            } else {
                t("Адрес сайта, например example.com", "A site address, e.g. example.com")
            };
            let auto = url.map(|u| services::name_of(&u)).unwrap_or_default();
            return vec![
                field("address", "example.com", self.address.clone()).title(t("Адрес сайта", "Site address")).on(true).error(wrong),
                field("name", auto, self.name.clone()).title(t("Название", "Name")),
                field("deny", "", self.deny.clone()).title(t("Текст блокировки", "Blocked page text")).note(
                    t("Если он есть на странице, сервис считается недоступным", "If the page has it, the service counts as unavailable"),
                    0,
                ),
            ];
        }
        let list = &app.settings.services;
        let mut out: Vec<R> = list
            .iter()
            .enumerate()
            .map(|(i, s)| {
                let mut tools = Vec::new();
                if i > 0 {
                    tools.push(item("up", "arrow_upward", t("Выше", "Move up")));
                }
                tools.push(item("x", "close", t("Убрать", "Remove")));
                let own = s.ready().is_none();
                row("entry", format!("at:{}", s.key), s.title()).sub(if own { s.host() } else { String::new() }).on(own).opts(tools)
            })
            .collect();
        if out.is_empty() {
            out.push(text(t("Сервисов пока нет", "No services yet")).on(true));
        }
        out.push(row("head", "more", t("Добавить", "Add")));
        if list.len() >= MAX {
            out.push(
                text(
                    t("Можно выбрать до %1", "You can select up to %1")
                        .replace("%1", &plural(MAX as i64, "сервиса", "сервисов", "сервисов", "service")),
                )
                .on(true),
            );
            return out;
        }
        let mut more: Vec<O> = READY.iter().filter(|r| !list.iter().any(|s| s.key == r.key)).map(|r| opt(r.key, r.title())).collect();
        more.push(item("\u{1}own", "add", t("Добавить свой", "Add custom")));
        out.push(chips("add", more));
        out
    }

    fn buttons(&self, _: &App) -> Vec<O> {
        if self.own {
            return vec![cancel(), btn("save", t("Сохранить", "Save"), "main").off(services::address(&self.address).is_none())];
        }
        vec![btn("close", t("Готово", "Done"), "main")]
    }

    fn back(&mut self, _: &mut App) -> bool {
        std::mem::take(&mut self.own)
    }

    fn act(&mut self, app: &mut App, id: &str, v: &str) -> bool {
        let mut list = app.settings.services.clone();
        match id {
            "address" => self.address = v.into(),
            "name" => self.name = left(v, services::MAX_NAME),
            "deny" => self.deny = v.into(),
            "add" if v == "\u{1}own" => *self = Services { own: true, ..Default::default() },
            "add" => {
                if list.len() < MAX && services::of(v).is_some() {
                    list.push(Service::known(v));
                    Services::save(app, &list);
                }
            }
            "save" => {
                let Some(url) = services::address(&self.address) else { return true };
                let name = if self.name.trim().is_empty() { services::name_of(&url) } else { self.name.trim().to_string() };
                let made = Service { key: self.key.clone(), name, url, icon: 0, deny: self.deny.trim().into() };
                match list.iter_mut().find(|s| s.key == self.key) {
                    Some(s) => *s = Service { icon: s.icon, ..made },
                    None => list.push(Service { key: new_id(), ..made }),
                }
                Services::save(app, &list);
                self.own = false;
            }
            _ => {
                let Some(i) = id.strip_prefix("at:").and_then(|k| list.iter().position(|s| s.key == k)) else { return true };
                match v {
                    "up" if i > 0 => list.swap(i, i - 1),
                    "x" => {
                        list.remove(i);
                    }
                    _ => {
                        let s = list[i].clone();
                        *self = Services { own: true, key: s.key, address: s.url, name: s.name, deny: s.deny };
                        return true;
                    }
                }
                Services::save(app, &list);
            }
        }
        true
    }
}

struct Fact {
    k: String,
    v: String,
    copy: bool,
    secret: bool,
}

pub struct Details {
    sub: String,
    remarks: String,
    name: String,
    ready: bool,
    error: String,
    groups: Vec<(String, Vec<Fact>)>,
    json: String,
    open: bool,
    seen: Vec<String>,
}

pub fn details(app: &mut App, sub: &str, remarks: &str) {
    let Some(body) = store::body(sub) else { return };
    let name = by_remarks(app.servers_in(sub), remarks).map(|s: &Server| s.name.clone()).unwrap_or_default();
    let asked = remarks.to_string();
    open(
        app,
        Details {
            sub: sub.into(),
            remarks: remarks.into(),
            name,
            ready: false,
            error: String::new(),
            groups: Vec::new(),
            json: String::new(),
            open: false,
            seen: Vec::new(),
        },
    );
    app.core.request(json!({"cmd": "details", "text": body, "profile": remarks}), move |app, r| {
        let Some(d) = app.dialogs.find::<Details>().filter(|d| d.remarks == asked) else { return };
        d.ready = true;
        d.error = str_of(&r, "error");
        if let Some(o) = r.get("details").and_then(Value::as_object) {
            d.json = str_of(o, "json");
            let fact = |f: &Obj| Fact {
                k: str_of(f, "k"),
                v: str_of(f, "v"),
                copy: bool_of(f, "copy", false),
                secret: bool_of(f, "secret", false),
            };
            d.groups = array(o.get("groups"))
                .iter()
                .filter_map(Value::as_object)
                .map(|g| (str_of(g, "title"), array(g.get("rows")).iter().filter_map(Value::as_object).map(fact).collect()))
                .collect();
        }
        app.mark(DIALOG);
    });
}

impl Details {
    fn fact(&self, id: &str) -> Option<&Fact> {
        let (g, i) = id.strip_prefix("f:")?.split_once(':')?;
        self.groups.get(g.parse::<usize>().ok()?)?.1.get(i.parse::<usize>().ok()?)
    }
}

impl Dlg for Details {
    fn head(&self, _: &App) -> Head {
        Head {
            width: 540, tall: true, ..Head::new(if self.name.is_empty() { t("Подробности", "Details") } else { self.name.clone() })
        }
    }

    fn rows(&self, app: &App) -> Vec<R> {
        if !self.ready {
            return vec![row("wait", "", "")];
        }
        let mut out = Vec::new();
        let members = by_remarks(app.servers_in(&self.sub), &self.remarks).map(|s| s.members.as_slice()).unwrap_or_default();
        if !members.is_empty() {
            out.push(row("head", "members", t("Серверы балансера", "Balancer servers")).on(true));
            out.extend(members.iter().map(|m| {
                let (ping, tone) = crate::list::ping_text(app.pings_of(&self.sub).get(&m.remarks));
                let mark = if app.is_current(&self.sub) && m.remarks == app.profile() {
                    vec![btn("", t("Выбран", "Selected"), "tag").on(true)]
                } else {
                    Vec::new()
                };
                row("entry", format!("at:{}", m.remarks), m.name.clone())
                    .sub(m.short_kind())
                    .flag(m.flag.clone())
                    .value(ping)
                    .tone(tone)
                    .on(m.usable())
                    .opts(mark)
            }));
        }
        if !self.error.is_empty() {
            out.push(text(self.error.clone()).tone(BAD));
        }
        for (g, (title, facts)) in self.groups.iter().enumerate() {
            let first = out.is_empty();
            out.push(row("head", format!("g{g}"), title.clone()).on(first));
            out.extend(facts.iter().enumerate().map(|(i, f)| {
                let id = format!("f:{g}:{i}");
                let hidden = f.secret && !self.seen.contains(&id);
                let tail: String = f.v.chars().skip(f.v.chars().count().saturating_sub(4)).collect();
                let v = if hidden { format!("••••••••{tail}") } else { f.v.clone() };
                let mut tools = Vec::new();
                if f.secret {
                    let (glyph, tip) =
                        if hidden { ("visibility", t("Показать", "Show")) } else { ("visibility_off", t("Скрыть", "Hide")) };
                    tools.push(item("eye", glyph, tip));
                }
                if f.copy || f.secret {
                    tools.push(item("copy", "content_copy", t("Скопировать", "Copy")));
                }
                row("entry", id, f.k.clone()).sub(v).opts(tools)
            }));
        }
        if !self.json.is_empty() {
            let lines: Vec<&str> = self.json.lines().collect();
            let long = lines.len() > 10;
            let shown = if long && !self.open { lines[..10].join("\n") + "\n…" } else { self.json.clone() };
            out.push(row("head", "json", t("Конфигурация JSON", "JSON configuration")));
            out.push(row("code", "body", "").value(shown));
            let mut b = vec![btn("copy", t("Скопировать", "Copy"), "soft").icon("content_copy")];
            if long {
                b.push(btn("more", if self.open { t("Свернуть", "Collapse") } else { t("Развернуть", "Expand") }, "flat"));
            }
            out.push(row("gap", "gj", ""));
            out.push(btns("json", b));
        }
        out
    }

    fn act(&mut self, app: &mut App, id: &str, v: &str) -> bool {
        if let Some(remarks) = id.strip_prefix("at:") {
            app.choose(&self.sub, remarks);
            return true;
        }
        match (id, v) {
            ("json", "copy") => app.copy_said(&self.json),
            ("json", _) => self.open = !self.open,
            (_, "eye") => {
                let had = self.seen.len();
                self.seen.retain(|x| x != id);
                if self.seen.len() == had {
                    self.seen.push(id.into());
                }
            }
            (_, "copy") => {
                if let Some(v) = self.fact(id).map(|f| f.v.clone()) {
                    app.copy_said(&v);
                }
            }
            _ => {}
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::split_countries;

    fn split(servers: &[&str], picked: &[&str]) -> (String, String) {
        let own = |l: &[&str]| l.iter().map(|c| c.to_string()).collect::<Vec<_>>();
        let (near, far) = split_countries(own(servers), &own(picked));
        (near.join(" "), far.join(" "))
    }

    #[test]
    fn marked_countries_and_the_largest_ones_stay_in_sight() {
        let all = ["DE", "DE", "NL", "NL", "NL", "FI", "FI", "PL", "RU", "US"];
        assert_eq!(split(&all, &[]).0, "NL DE FI");
        assert_eq!(split(&all, &["RU"]).0, "RU NL DE");
        assert_eq!(split(&all, &["RU", "US", "PL", "KZ"]).0.split(' ').count(), 4);
        assert_eq!(split(&all, &[]).1.split(' ').count(), 3);
        assert_eq!(split(&["DE", "DE", "NL", "NL", "FI", "FI", "PL"], &[]).1, "");
        assert_eq!(split(&[], &[]), (String::new(), String::new()));
    }
}
