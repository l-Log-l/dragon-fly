//! Пишет классы Java по описанию протокола: `cargo run -p bridge --bin java`.

use crate::protocol::{stamp, Note, ORDERS, QUESTIONS, RECORDS};
use std::fmt::Write;

/// Пакет этих классов и их папка от корня исходников Java.
pub const PACKAGE: &str = "dev.dragonfly.engine.protocol";

const TITLE: &str = "// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.\n";

/// Поле в Java: имена его частей, их вид и размер. `None` — это объект, который пишет и читает себя сам.
struct Part {
    kind: &'static str,
    /// Приписки к имени: `X`, `Y`, `Z`; у одного числа — пустая.
    tails: &'static [&'static str],
    size: usize,
    /// Имя действия `ByteBuffer` без `put` и `get`.
    verb: &'static str,
}

fn part(kind: &str) -> Option<Part> {
    let part = |kind, tails, size, verb| Some(Part { kind, tails, size, verb });
    match kind {
        "byte" => part("int", &[""], 1, ""),
        "boolean" => part("boolean", &[""], 1, ""),
        "short" => part("int", &[""], 2, "Short"),
        "int" => part("int", &[""], 4, "Int"),
        "long" => part("long", &[""], 8, "Long"),
        "float" => part("float", &[""], 4, "Float"),
        "cell" => part("int", &["X", "Y", "Z"], 4, "Int"),
        "vector" => part("float", &["X", "Y", "Z"], 4, "Float"),
        "point" => part("long", &["X", "Y", "Z"], 8, "Long"),
        "turn" => part("int", &["X", "Y", "Z", "W"], 4, "Int"),
        _ => None,
    }
}

/// Вид объекта и как узнать его размер.
fn object(kind: &str) -> (&str, Option<usize>) {
    match kind {
        "pose" => ("Pose", Some(40)),
        "states" => ("States", None),
        "boxes" => ("Boxes", None),
        "shapes" => ("CellShapes", None),
        "masses" => ("CellMasses", None),
        "mask" => ("Mask", None),
        "solids" => ("Solids", None),
        "ids" => ("Ids", None),
        "curve" => ("Curve", None),
        "bends" => ("Bends", None),
        record => {
            let note = RECORDS.iter().find(|n| n.name == record);
            (record, Some(note.map_or(0, |n| size(n).0)))
        }
    }
}

/// Размер полей: постоянная часть и слагаемые, которые знает только объект.
fn size(note: &Note) -> (usize, String) {
    let mut fixed = 0;
    let mut open = String::new();
    for (name, kind, _) in note.fields {
        match part(kind) {
            Some(p) => fixed += p.size * p.tails.len(),
            None => match object(kind).1 {
                Some(size) => fixed += size,
                None => _ = write!(open, " + {}.size()", camel(name)),
            },
        }
    }
    (fixed, open)
}

fn camel(name: &str) -> String {
    let mut out = String::new();
    let mut raise = false;
    for c in name.chars() {
        if c == '_' {
            raise = true;
        } else if raise {
            out.extend(c.to_uppercase());
            raise = false;
        } else {
            out.push(c);
        }
    }
    out
}

fn lower(name: &str) -> String {
    let mut chars = name.chars();
    chars.next().map_or(String::new(), |c| c.to_lowercase().chain(chars).collect())
}

/// Пояснение: разметку Rust — в разметку Java.
fn about(text: &str) -> String {
    let mut out = String::new();
    let mut open = false;
    for c in text.trim().chars() {
        match c {
            '`' if open => out.push('}'),
            '`' => out.push_str("{@code "),
            c => out.push(c),
        }
        open ^= c == '`';
    }
    out
}

fn comment(out: &mut String, tab: &str, text: &str, fields: &[(String, String)]) {
    if text.is_empty() && fields.is_empty() {
        return;
    }
    if fields.is_empty() {
        let _ = writeln!(out, "{tab}/** {text} */");
        return;
    }
    let _ = writeln!(out, "{tab}/**\n{tab} * {text}\n{tab} *");
    for (name, what) in fields {
        let _ = writeln!(out, "{tab} * @param {name} {what}");
    }
    let _ = writeln!(out, "{tab} */");
}

fn put(out: &mut String, tab: &str, from: &str, name: &str, kind: &str) {
    match part(kind) {
        Some(p) => {
            for tail in p.tails {
                let _ = match kind {
                    "byte" => writeln!(out, "{tab}bytes.put((byte) {from}{name});"),
                    "boolean" => writeln!(out, "{tab}bytes.put((byte) ({from}{name} ? 1 : 0));"),
                    "short" => writeln!(out, "{tab}bytes.putShort((short) {from}{name});"),
                    _ => writeln!(out, "{tab}bytes.put{}({from}{name}{tail});", p.verb),
                };
            }
        }
        None => _ = writeln!(out, "{tab}{from}{name}.write(bytes);"),
    }
}

/// Класс, который пишет сообщения подряд.
fn messages(name: &str, title: &str, notes: &[Note]) -> String {
    let mut out = format!("package {PACKAGE};\n\nimport java.nio.ByteBuffer;\n\n{TITLE}");
    let _ = writeln!(out, "\n/** {title} */\npublic final class {name} extends Messages {{");
    for note in notes {
        let mut params = Vec::new();
        let mut notes = Vec::new();
        for (field, kind, what) in note.fields {
            let field = camel(field);
            let first = match part(kind) {
                Some(p) => {
                    p.tails.iter().for_each(|tail| params.push(format!("{} {field}{tail}", p.kind)));
                    format!("{field}{}", p.tails[0])
                }
                None => {
                    params.push(format!("{} {field}", object(kind).0));
                    field
                }
            };
            if !what.is_empty() {
                notes.push((first, about(what)));
            }
        }
        out.push('\n');
        comment(&mut out, "\t", &about(note.about), &notes);
        let (fixed, open) = size(note);
        let _ = writeln!(out, "\tpublic void {}({}) {{", lower(note.name), params.join(", "));
        if note.fields.is_empty() {
            let _ = writeln!(out, "\t\tbegin({}, 0);\n\t}}", note.code);
            continue;
        }
        let _ = writeln!(out, "\t\tByteBuffer bytes = begin({}, {fixed}{open});", note.code);
        for (field, kind, _) in note.fields {
            put(&mut out, "\t\t", "", &camel(field), kind);
        }
        out.push_str("\t}\n");
    }
    out.push_str("}\n");
    out
}

/// Запись с открытыми полями: одну и ту же читают много раз, ничего не создавая.
fn record(note: &Note) -> String {
    let mut out = format!("package {PACKAGE};\n\nimport java.nio.ByteBuffer;\n\n{TITLE}\n");
    comment(&mut out, "", &about(note.about), &[]);
    let _ = writeln!(out, "public final class {} {{", note.name);
    let _ = writeln!(out, "\t/** Байт в сообщении. */\n\tpublic static final int SIZE = {};\n", size(note).0);
    let (mut read, mut write) = (String::new(), String::new());
    for (field, kind, what) in note.fields {
        let field = camel(field);
        comment(&mut out, "\t", &about(what), &[]);
        match part(kind) {
            Some(p) => {
                let names: Vec<String> = p.tails.iter().map(|tail| format!("{field}{tail}")).collect();
                let _ = writeln!(out, "\tpublic {} {};", p.kind, names.join(", "));
                for name in &names {
                    let _ = match *kind {
                        "byte" => writeln!(read, "\t\t{name} = bytes.get() & 255;"),
                        "boolean" => writeln!(read, "\t\t{name} = bytes.get() != 0;"),
                        "short" => writeln!(read, "\t\t{name} = bytes.getShort();"),
                        _ => writeln!(read, "\t\t{name} = bytes.get{}();", p.verb),
                    };
                }
            }
            None if *kind == "pose" => {
                let _ = writeln!(out, "\tpublic Pose {field} = Pose.ZERO;");
                let _ = writeln!(read, "\t\t{field} = Pose.read(bytes);");
            }
            None => {
                let kind = object(kind).0;
                let _ = writeln!(out, "\tpublic final {kind} {field} = new {kind}();");
                let _ = writeln!(read, "\t\t{field}.read(bytes);");
            }
        }
        put(&mut write, "\t\t", "", &field, kind);
    }
    let _ = write!(out, "\n\tpublic void read(ByteBuffer bytes) {{\n{read}\t}}\n\n\tpublic void write(ByteBuffer bytes) {{\n{write}\t}}\n}}\n");
    out
}

/// Все файлы: имя и текст.
pub fn files() -> Vec<(String, String)> {
    let mut out = vec![
        ("Orders.java".into(), messages("Orders", "Приказы миру: движок исполнит их по порядку.", ORDERS)),
        ("Questions.java".into(), messages("Questions", "Вопросы миру: ответ нужен сразу.", QUESTIONS)),
        (
            "Protocol.java".into(),
            format!(
                "package {PACKAGE};\n\n{TITLE}\n/** Отпечаток протокола: у движка должен быть такой же. */\npublic final class Protocol {{\n\tpublic static final long STAMP = 0x{:016X}L;\n\n\tprivate Protocol() {{\n\t}}\n}}\n",
                stamp()
            ),
        ),
    ];
    out.extend(RECORDS.iter().map(|note| (format!("{}.java", note.name), record(note))));
    out
}
