//! Extensible capability-aware source adapter contract.

use crate::library::{ChapterMetadata, SourceId, WorkId, WorkMetadata};
use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SourceDescriptor {
    pub id: SourceId,
    pub name: String,
    pub base_url: Option<String>,
    pub language: Option<String>,
    pub version: String,
    pub capabilities: SourceCapabilities,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct SourceCapabilities {
    pub search: bool,
    pub catalogue: bool,
    pub filters: bool,
    pub details: bool,
    pub chapters: bool,
    pub page_images: bool,
    pub authentication: bool,
    pub novels: bool,
}

#[derive(Clone, Debug, Default)]
pub struct SearchQuery {
    pub query: String,
    pub page: u32,
    pub filters: BTreeMap<String, String>,
}

#[async_trait]
pub trait MangaSource: Send + Sync {
    fn descriptor(&self) -> &SourceDescriptor;
    async fn search(&self, query: SearchQuery) -> Result<Vec<WorkMetadata>, SourceError>;
    async fn details(&self, work: &WorkId) -> Result<WorkMetadata, SourceError>;
    async fn chapters(&self, work: &WorkId) -> Result<Vec<ChapterMetadata>, SourceError>;
    async fn page_images(&self, chapter: &ChapterMetadata) -> Result<Vec<String>, SourceError>;
}

#[derive(Debug, thiserror::Error)]
pub enum SourceError {
    #[error("the source does not support this operation")]
    Unsupported,
    #[error("the source returned malformed or incomplete data: {0}")]
    InvalidData(String),
    #[error("authentication is required")]
    AuthenticationRequired,
    #[error("the source request failed: {0}")]
    Request(String),
}
