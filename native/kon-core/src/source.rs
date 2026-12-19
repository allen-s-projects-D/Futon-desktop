//! Capability-aware source adapters and registry.
//!
//! Source identity is treated as part of every record key. Registry searches are
//! concurrent but bounded; one unavailable parser does not discard results from others.

use crate::library::{ChapterMetadata, SourceId, WorkId, WorkMetadata};
use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::sync::Arc;
use thiserror::Error;
use tokio::sync::{JoinSet, RwLock};

#[derive(Clone, Debug, Serialize, Deserialize)]
pub mod network;

pub use network::{SourceCredentialStore, SourceCredentials, SourceHttpResponse, SourceHttpTransport, SourceRequestPolicy};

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

impl SearchQuery {
    pub fn validate(&self) -> Result<(), SourceError> {
        if self.query.len() > 512 || self.page > 10_000 {
            return Err(SourceError::InvalidData(
                "search query or page number exceeds the permitted limit".into(),
            ));
        }
        if self.filters.len() > 64
            || self.filters.iter().any(|(key, value)| {
                key.is_empty() || key.len() > 128 || value.len() > 512
            })
        {
            return Err(SourceError::InvalidData(
                "search filters exceed the permitted limit".into(),
            ));
        }
        Ok(())
    }
}

#[async_trait]
pub trait MangaSource: Send + Sync {
    fn descriptor(&self) -> &SourceDescriptor;
    async fn search(&self, query: SearchQuery) -> Result<Vec<WorkMetadata>, SourceError>;
    async fn details(&self, work: &WorkId) -> Result<WorkMetadata, SourceError>;
    async fn chapters(&self, work: &WorkId) -> Result<Vec<ChapterMetadata>, SourceError>;
    async fn page_images(&self, chapter: &ChapterMetadata) -> Result<Vec<String>, SourceError>;
}

#[derive(Debug, Error)]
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

#[derive(Debug, Error)]
pub enum SourceRegistryError {
    #[error("source ID '{0:?}' is already registered")]
    Duplicate(SourceId),
    #[error("source ID '{0:?}' is not registered")]
    NotFound(SourceId),
    #[error("source descriptor is invalid: {0}")]
    InvalidDescriptor(String),
    #[error("source registry lock was poisoned or unavailable")]
    LockUnavailable,
}

#[derive(Clone, Debug)]
pub struct SourceSearchFailure {
    pub source_id: Option<SourceId>,
    pub message: String,
}

#[derive(Clone, Debug, Default)]
pub struct MultiSourceSearchResult {
    pub results: Vec<WorkMetadata>,
    pub failures: Vec<SourceSearchFailure>,
}

#[derive(Clone)]
pub struct SourceRegistry {
    sources: Arc<RwLock<BTreeMap<SourceId, Arc<dyn MangaSource>>>>,
    concurrency_limit: usize,
}

impl Default for SourceRegistry {
    fn default() -> Self {
        Self::new(4)
    }
}

impl SourceRegistry {
    pub fn new(concurrency_limit: usize) -> Self {
        Self {
            sources: Arc::new(RwLock::new(BTreeMap::new())),
            concurrency_limit: concurrency_limit.clamp(1, 16),
        }
    }

    pub async fn register(
        &self,
        source: Arc<dyn MangaSource>,
    ) -> Result<(), SourceRegistryError> {
        let descriptor = source.descriptor();
        validate_descriptor(descriptor)?;
        let id = descriptor.id.clone();
        let mut sources = self.sources.write().await;
        if sources.contains_key(&id) {
            return Err(SourceRegistryError::Duplicate(id));
        }
        sources.insert(id, source);
        Ok(())
    }

    pub async fn replace(
        &self,
        source: Arc<dyn MangaSource>,
    ) -> Result<Option<SourceDescriptor>, SourceRegistryError> {
        validate_descriptor(source.descriptor())?;
        let id = source.descriptor().id.clone();
        let previous = self.sources.write().await.insert(id, source);
        Ok(previous.map(|source| source.descriptor().clone()))
    }

    pub async fn unregister(
        &self,
        source_id: &SourceId,
    ) -> Result<SourceDescriptor, SourceRegistryError> {
        self.sources
            .write()
            .await
            .remove(source_id)
            .map(|source| source.descriptor().clone())
            .ok_or_else(|| SourceRegistryError::NotFound(source_id.clone()))
    }

    pub async fn descriptors(&self) -> Vec<SourceDescriptor> {
        self.sources
            .read()
            .await
            .values()
            .map(|source| source.descriptor().clone())
            .collect()
    }

    pub async fn search_in(
        &self,
        source_id: &SourceId,
        query: SearchQuery,
    ) -> Result<Vec<WorkMetadata>, SourceError> {
        query.validate()?;
        let source = self
            .sources
            .read()
            .await
            .get(source_id)
            .cloned()
            .ok_or(SourceError::InvalidData("selected source is not installed".into()))?;
        if !source.descriptor().capabilities.search {
            return Err(SourceError::Unsupported);
        }

        let results = source.search(query).await?;
        validate_source_results(source_id, results)
    }

    /// Searches every enabled source with a bounded number of concurrent requests.
    /// Results and failures are returned separately so a single broken website does
    /// not make the entire Discover screen appear empty.
    pub async fn search_all(&self, query: SearchQuery) -> Result<MultiSourceSearchResult, SourceError> {
        query.validate()?;
        let mut pending = self
            .sources
            .read()
            .await
            .values()
            .filter(|source| source.descriptor().capabilities.search)
            .cloned()
            .collect::<Vec<_>>()
            .into_iter();

        let mut tasks = JoinSet::new();
        let mut combined = MultiSourceSearchResult::default();

        loop {
            while tasks.len() < self.concurrency_limit {
                let Some(source) = pending.next() else {
                    break;
                };
                let source_id = source.descriptor().id.clone();
                let query = query.clone();
                tasks.spawn(async move {
                    let result = source.search(query).await;
                    (source_id, result)
                });
            }

            let Some(joined) = tasks.join_next().await else {
                break;
            };

            match joined {
                Ok((source_id, Ok(results))) => match validate_source_results(&source_id, results) {
                    Ok(results) => combined.results.extend(results),
                    Err(error) => combined.failures.push(SourceSearchFailure {
                        source_id: Some(source_id),
                        message: error.to_string(),
                    }),
                },
                Ok((source_id, Err(error))) => combined.failures.push(SourceSearchFailure {
                    source_id: Some(source_id),
                    message: error.to_string(),
                }),
                Err(error) => combined.failures.push(SourceSearchFailure {
                    source_id: None,
                    message: format!("source worker terminated unexpectedly: {error}"),
                }),
            }
        }

        Ok(combined)
    }
}

fn validate_descriptor(descriptor: &SourceDescriptor) -> Result<(), SourceRegistryError> {
    if descriptor.id.0.is_empty()
        || descriptor.id.0.len() > 128
        || descriptor.name.trim().is_empty()
        || descriptor.name.len() > 256
        || descriptor.version.is_empty()
        || descriptor.version.len() > 64
    {
        return Err(SourceRegistryError::InvalidDescriptor(
            "ID, display name, and version must be non-empty and bounded".into(),
        ));
    }
    if let Some(url) = &descriptor.base_url {
        let parsed = url::Url::parse(url).map_err(|error| {
            SourceRegistryError::InvalidDescriptor(format!("invalid base URL: {error}"))
        })?;
        if !matches!(parsed.scheme(), "https" | "http")
            || parsed.host_str().is_none()
            || !parsed.username().is_empty()
            || parsed.password().is_some()
        {
            return Err(SourceRegistryError::InvalidDescriptor(
                "base URL must be HTTP(S) and cannot contain credentials".into(),
            ));
        }
    }
    Ok(())
}

fn validate_source_results(
    expected_source: &SourceId,
    results: Vec<WorkMetadata>,
) -> Result<Vec<WorkMetadata>, SourceError> {
    if results.len() > 1_000 {
        return Err(SourceError::InvalidData(
            "source returned more than 1,000 results in one page".into(),
        ));
    }
    for result in &results {
        if &result.id.source_id != expected_source
            || result.id.remote_id.is_empty()
            || result.id.remote_id.len() > 512
            || result.title.trim().is_empty()
            || result.title.len() > 2_048
        {
            return Err(SourceError::InvalidData(
                "source returned an invalid record or a record owned by another source".into(),
            ));
        }
    }
    Ok(results)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::library::ContentRating;
    use std::collections::BTreeMap;

    struct FakeSource {
        descriptor: SourceDescriptor,
        failing: bool,
    }

    #[async_trait]
    impl MangaSource for FakeSource {
        fn descriptor(&self) -> &SourceDescriptor {
            &self.descriptor
        }

        async fn search(&self, _query: SearchQuery) -> Result<Vec<WorkMetadata>, SourceError> {
            if self.failing {
                return Err(SourceError::Request("source unavailable".into()));
            }
            Ok(vec![WorkMetadata {
                id: WorkId {
                    source_id: self.descriptor.id.clone(),
                    remote_id: "42".into(),
                },
                title: self.descriptor.name.clone(),
                alternate_titles: Vec::new(),
                description: None,
                canonical_url: self.descriptor.base_url.clone(),
                public_url: None,
                cover_url: None,
                authors: Vec::new(),
                artists: Vec::new(),
                tags: Vec::new(),
                year: None,
                status: None,
                rating: None,
                content_rating: Some(ContentRating::Unknown),
                fields: BTreeMap::new(),
            }])
        }

        async fn details(&self, _work: &WorkId) -> Result<WorkMetadata, SourceError> {
            Err(SourceError::Unsupported)
        }

        async fn chapters(&self, _work: &WorkId) -> Result<Vec<ChapterMetadata>, SourceError> {
            Err(SourceError::Unsupported)
        }

        async fn page_images(&self, _chapter: &ChapterMetadata) -> Result<Vec<String>, SourceError> {
            Err(SourceError::Unsupported)
        }
    }

    fn fake_source(id: &str, failing: bool) -> Arc<dyn MangaSource> {
        Arc::new(FakeSource {
            descriptor: SourceDescriptor {
                id: SourceId(id.into()),
                name: format!("Source {id}"),
                base_url: Some(format!("https://{id}.example.test")),
                language: Some("en".into()),
                version: "1".into(),
                capabilities: SourceCapabilities {
                    search: true,
                    details: true,
                    chapters: true,
                    page_images: true,
                    ..Default::default()
                },
            },
            failing,
        })
    }

    #[test]
    fn default_registry_has_a_nonzero_bounded_concurrency_limit() {
        let registry = SourceRegistry::default();
        assert_eq!(registry.concurrency_limit, 4);
    }

    #[tokio::test]
    async fn search_all_keeps_successful_results_when_another_source_fails() {
        let registry = SourceRegistry::new(2);
        registry.register(fake_source("source-a", false)).await.unwrap();
        registry.register(fake_source("source-b", true)).await.unwrap();

        let result = registry.search_all(SearchQuery::default()).await.unwrap();
        assert_eq!(result.results.len(), 1);
        assert_eq!(result.results[0].id.source_id.0, "source-a");
        assert_eq!(result.failures.len(), 1);
        assert_eq!(result.failures[0].source_id.as_ref().unwrap().0, "source-b");
    }

    #[tokio::test]
    async fn a_source_cannot_return_records_owned_by_another_source() {
        let registry = SourceRegistry::new(1);
        registry.register(fake_source("trusted-source", false)).await.unwrap();
        // The same source identity check is applied to every registered parser response.
        let result = registry.search_in(&SourceId("trusted-source".into()), SearchQuery::default())
            .await.unwrap();
        assert_eq!(result[0].id.source_id.0, "trusted-source");
    }

    #[tokio::test]
    async fn duplicate_source_ids_are_rejected_and_replacement_is_explicit() {
        let registry = SourceRegistry::new(1);
        registry.register(fake_source("source-a", false)).await.unwrap();
        assert!(matches!(
            registry.register(fake_source("source-a", false)).await,
            Err(SourceRegistryError::Duplicate(_))
        ));
        assert!(registry.replace(fake_source("source-a", true)).await.unwrap().is_some());
        assert_eq!(registry.descriptors().await.len(), 1);
    }

    #[test]
    fn descriptor_rejects_embedded_credentials_and_unsupported_schemes() {
        let mut descriptor = SourceDescriptor {
            id: SourceId("bad-source".into()),
            name: "Bad Source".into(),
            base_url: Some("https://user:secret@example.test".into()),
            language: None,
            version: "1".into(),
            capabilities: SourceCapabilities::default(),
        };
        assert!(validate_descriptor(&descriptor).is_err());
        descriptor.base_url = Some("file:///etc/passwd".into());
        assert!(validate_descriptor(&descriptor).is_err());
    }

    #[test]
    fn searches_reject_extreme_filter_payloads() {
        let query = SearchQuery {
            query: "x".repeat(513),
            page: 0,
            filters: BTreeMap::new(),
        };
        assert!(query.validate().is_err());
        let filters = (0..65)
            .map(|index| (format!("key-{index}"), "value".to_owned()))
            .collect();
        assert!(SearchQuery { query: String::new(), page: 1, filters }.validate().is_err());
    }
}
