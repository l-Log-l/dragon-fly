//! Пишет классы протокола в исходники мода.
//!
//! `cargo run -p bridge --bin java` — в `mod/src/main/java`, или в папку из первого аргумента.

use dragonfly_engine::java::{files, PACKAGE};
use std::path::PathBuf;

fn main() -> std::io::Result<()> {
    let root = std::env::args().nth(1).map_or_else(|| PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../mod/src/main/java"), PathBuf::from);
    let folder = root.join(PACKAGE.replace('.', "/"));
    std::fs::create_dir_all(&folder)?;
    let files = files();
    for (name, text) in &files {
        let path = folder.join(name);
        if std::fs::read_to_string(&path).ok().as_deref() != Some(text) {
            std::fs::write(&path, text)?;
            println!("{}", path.display());
        }
    }
    println!("классов протокола: {}", files.len());
    Ok(())
}
