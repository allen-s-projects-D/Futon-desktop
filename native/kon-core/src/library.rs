//! Source-scoped work, chapter, metadata, and reading-progress models.
//! Remote IDs are not globally unique; source identity is part of every key.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(transparent)]
pub struct SourceId(pub String);

#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub struct WorkId {
    pub source_id: SourceId,
    pub remote_id: String,
}

#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub struct ChapterId {
    pub work_id: WorkId,
    pub remote_id: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum ContentRating {
    Unknown,
    Everyone,
    Teen,
    Mature,
    Explicit,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MetadataValue<T> {
    pub value: T,
    pub origin: MetadataOrigin,
    pub observed_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum MetadataOrigin {
    SourceParser { source_id: SourceId },
    UserOverride,
    TrackingProvider { provider: String },
    ImportedRecord,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct WorkMetadata {
    pub id: WorkId,
    pub title: String,
    pub alternate_titles: Vec<String>,
    pub description: Option<String>,
    pub canonical_url: Option<String>,
    pub public_url: Option<String>,
    pub cover_url: Option<String>,
    pub authors: Vec<String>,
    pub artists: Vec<String>,
    pub tags: Vec<String>,
    pub year: Option<i32>,
    pub status: Option<String>,
    pub rating: Option<f32>,
    pub content_rating: Option<ContentRating>,
    pub fields: BTreeMap<String, serde_json::Value>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ChapterMetadata {
    pub id: ChapterId,
    pub title: String,
    pub number: Option<f64>,
    pub volume: Option<String>,
    pub published_at: Option<i64>,
    pub url: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ReadingProgress {
    pub chapter_id: ChapterId,
    pub page_index: u32,
    pub scroll_offset: f32,
    pub percent: f32,
    pub updated_at: i64,
    pub completed: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn source_is_part_of_remote_identity() {
        let first = WorkId { source_id: SourceId("source-a".into()), remote_id: "42".into() };
        let second = WorkId { source_id: SourceId("source-b".into()), remote_id: "42".into() };
        assert_ne!(first, second);
    }

    #[test]
    fn progress_keeps_the_source_scoped_chapter_reference() {
        let progress = ReadingProgress {
            chapter_id: ChapterId {
                work_id: WorkId {
                    source_id: SourceId("mangadex".into()),
                    remote_id: "work-123".into(),
                },
                remote_id: "chapter-456".into(),
            },
            page_index: 9,
            scroll_offset: 0.25,
            percent: 0.42,
            updated_at: 1_700_000_000,
            completed: false,
        };
        assert_eq!(progress.chapter_id.work_id.source_id.0, "mangadex");
        assert_eq!(progress.page_index, 9);
    }
}
