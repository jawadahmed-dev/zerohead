//! A file bookmark, which finds an app again after it was moved or renamed.

use std::path::{Path, PathBuf};

/// Makes a bookmark of `path`, base64.
pub(super) fn bookmark(_path: &Path) -> Option<String> {
    None
}

/// Where the file of a bookmark is now.
pub(super) fn follow(_bookmark: &str) -> Option<PathBuf> {
    None
}
