//! Platform-independent domain and infrastructure layer for Kon.
//! Keep this crate independent of GTK and Android frameworks.

pub mod error;
pub mod library;
pub mod moderation;
pub mod network;
pub mod reader;
pub mod secrets;
pub mod storage;
pub mod source;
pub mod sync;

pub use error::{KonError, Result};
