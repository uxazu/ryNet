pub const BUILD: &str = include_str!("../ui/build");

pub struct File {
    pub body: &'static [u8],
    pub kind: &'static str,
    pub gzip: bool,
    pub immutable: bool,
}

pub fn file(path: &str) -> Option<File> {
    let f = |body, kind, gzip, immutable| Some(File { body, kind, gzip, immutable });
    match path {
        "" | "index.html" => f(include_bytes!("../ui/index.html.gz"), "text/html; charset=utf-8", true, false),
        "yaml.js" => f(include_bytes!("../ui/yaml.js.gz"), "text/javascript; charset=utf-8", true, true),
        "flags.webp" => f(include_bytes!("../ui/flags.webp"), "image/webp", false, true),
        "rf-cyr.woff2" => f(include_bytes!("../ui/rf-cyr.woff2"), "font/woff2", false, true),
        "rf-lat.woff2" => f(include_bytes!("../ui/rf-lat.woff2"), "font/woff2", false, true),
        _ => None,
    }
}
