//! Platform-independent reader navigation and progress state.

use crate::library::{ChapterId, ReadingProgress, WorkId};
use serde::{Deserialize, Serialize};
use thiserror::Error;

const WEBTOON_BATCH_SIZE: u32 = 5;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReaderLayout {
    SinglePage,
    DoubleSpread,
    Webtoon,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReadingDirection {
    LeftToRight,
    RightToLeft,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReaderFit {
    Contain,
    Width,
    Height,
    Original,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReaderPalette {
    Light,
    Sepia,
    Dark,
    Amoled,
    Grayscale,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReaderRotation {
    None,
    Clockwise90,
    HalfTurn,
    CounterClockwise90,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct ReaderPreferences {
    pub layout: ReaderLayout,
    pub direction: ReadingDirection,
    pub fit: ReaderFit,
    pub palette: ReaderPalette,
    pub rotation: ReaderRotation,
    pub crop_margins: bool,
    pub e_ink_tones: u8,
}

impl Default for ReaderPreferences {
    fn default() -> Self {
        Self {
            layout: ReaderLayout::SinglePage,
            direction: ReadingDirection::RightToLeft,
            fit: ReaderFit::Contain,
            palette: ReaderPalette::Light,
            rotation: ReaderRotation::None,
            crop_margins: false,
            e_ink_tones: 16,
        }
    }
}

impl ReaderPreferences {
    pub fn validate(&self) -> Result<(), ReaderError> {
        if !matches!(self.e_ink_tones, 2 | 4 | 16) {
            return Err(ReaderError::InvalidPreferences(
                "E-Ink tone count must be 2, 4, or 16".into(),
            ));
        }
        Ok(())
    }
}

#[derive(Debug, Error)]
pub enum ReaderError {
    #[error("chapter has no pages")]
    EmptyChapter,
    #[error("chapter belongs to a different work")]
    WorkMismatch,
    #[error("reading progress is invalid")]
    InvalidProgress,
    #[error("reader preferences are invalid: {0}")]
    InvalidPreferences(String),
}

#[derive(Clone, Debug)]
pub struct ReaderSession {
    work_id: WorkId,
    chapter_id: ChapterId,
    page_count: u32,
    preferences: ReaderPreferences,
    page_index: u32,
    webtoon_scroll: f32,
    completed: bool,
}

impl ReaderSession {
    pub fn open(
        work_id: WorkId,
        chapter_id: ChapterId,
        page_count: u32,
        preferences: ReaderPreferences,
        saved_progress: Option<&ReadingProgress>,
    ) -> Result<Self, ReaderError> {
        if page_count == 0 {
            return Err(ReaderError::EmptyChapter);
        }
        if chapter_id.work_id != work_id {
            return Err(ReaderError::WorkMismatch);
        }
        preferences.validate()?;

        let saved = saved_progress.filter(|progress| {
            progress.chapter_id == chapter_id
                && progress.page_index < page_count
                && progress.percent.is_finite()
                && (0.0..=1.0).contains(&progress.percent)
                && progress.scroll_offset.is_finite()
                && progress.scroll_offset >= 0.0
        });

        let page_index = saved.map_or(0, |progress| progress.page_index);
        let webtoon_scroll = saved
            .map(|progress| (progress.scroll_offset as f32).clamp(0.0, 1.0))
            .unwrap_or(0.0);
        let completed = saved.is_some_and(|progress| progress.completed);

        Ok(Self {
            work_id,
            chapter_id,
            page_count,
            preferences,
            page_index,
            webtoon_scroll,
            completed,
        })
    }

    pub fn work_id(&self) -> &WorkId {
        &self.work_id
    }

    pub fn chapter_id(&self) -> &ChapterId {
        &self.chapter_id
    }

    pub fn page_count(&self) -> u32 {
        self.page_count
    }

    pub fn page_index(&self) -> u32 {
        self.page_index
    }

    pub fn preferences(&self) -> &ReaderPreferences {
        &self.preferences
    }

    pub fn set_preferences(&mut self, preferences: ReaderPreferences) -> Result<(), ReaderError> {
        preferences.validate()?;
        self.preferences = preferences;
        self.normalize_page_index();
        Ok(())
    }

    /// Page indices returned here are in visual left-to-right order. For RTL manga,
    /// the current pair is reversed so the right page appears first in reading order.
    pub fn visible_pages(&self) -> Vec<u32> {
        match self.preferences.layout {
            ReaderLayout::SinglePage => vec![self.page_index],
            ReaderLayout::DoubleSpread => {
                let mut pages = vec![self.page_index];
                if self.page_index + 1 < self.page_count {
                    pages.push(self.page_index + 1);
                }
                if self.preferences.direction == ReadingDirection::RightToLeft {
                    pages.reverse();
                }
                pages
            }
            ReaderLayout::Webtoon => {
                let start = self.webtoon_batch_start();
                let end = (start + WEBTOON_BATCH_SIZE).min(self.page_count);
                (start..end).collect()
            }
        }
    }

    pub fn can_go_next(&self) -> bool {
        match self.preferences.layout {
            ReaderLayout::Webtoon => self.webtoon_batch_start() + WEBTOON_BATCH_SIZE < self.page_count,
            ReaderLayout::SinglePage => self.page_index + 1 < self.page_count,
            ReaderLayout::DoubleSpread => self.page_index + 2 < self.page_count,
        }
    }

    pub fn next(&mut self) -> bool {
        if self.completed || !self.can_go_next() {
            return false;
        }
        self.page_index = match self.preferences.layout {
            ReaderLayout::SinglePage => self.page_index + 1,
            ReaderLayout::DoubleSpread => self.page_index.saturating_add(2),
            ReaderLayout::Webtoon => self.webtoon_batch_start() + WEBTOON_BATCH_SIZE,
        }
        .min(self.page_count - 1);
        self.webtoon_scroll = 0.0;
        true
    }

    pub fn previous(&mut self) -> bool {
        if self.completed {
            self.completed = false;
        }
        if self.page_index == 0 {
            return false;
        }
        self.page_index = match self.preferences.layout {
            ReaderLayout::SinglePage => self.page_index - 1,
            ReaderLayout::DoubleSpread => self.page_index.saturating_sub(2),
            ReaderLayout::Webtoon => self.webtoon_batch_start().saturating_sub(WEBTOON_BATCH_SIZE),
        };
        self.webtoon_scroll = 0.0;
        true
    }

    /// Updates normalized vertical scroll progress for a batched Webtoon chapter.
    pub fn set_webtoon_scroll(&mut self, normalized_offset: f32) -> Result<(), ReaderError> {
        if self.preferences.layout != ReaderLayout::Webtoon
            || !normalized_offset.is_finite()
            || !(0.0..=1.0).contains(&normalized_offset)
        {
            return Err(ReaderError::InvalidProgress);
        }
        self.webtoon_scroll = normalized_offset;
        Ok(())
    }

    /// Completion is an explicit action. Merely prefetching or rendering the final
    /// Webtoon batch never marks a chapter as read.
    pub fn finish_chapter(&mut self) {
        self.completed = true;
        self.page_index = self.page_count - 1;
        self.webtoon_scroll = 1.0;
    }

    pub fn is_completed(&self) -> bool {
        self.completed
    }

    pub fn progress(&self, updated_at: i64) -> ReadingProgress {
        let percent = if self.completed {
            1.0
        } else if self.preferences.layout == ReaderLayout::Webtoon {
            ((self.webtoon_batch_start() as f32 + self.webtoon_scroll * WEBTOON_BATCH_SIZE as f32)
                / self.page_count as f32)
                .clamp(0.0, 1.0)
        } else {
            let visible_end = match self.preferences.layout {
                ReaderLayout::SinglePage => self.page_index + 1,
                ReaderLayout::DoubleSpread => (self.page_index + 2).min(self.page_count),
                ReaderLayout::Webtoon => self.page_index + 1,
            };
            (visible_end as f32 / self.page_count as f32).clamp(0.0, 1.0)
        };

        ReadingProgress {
            chapter_id: self.chapter_id.clone(),
            page_index: self.page_index,
            scroll_offset: if self.preferences.layout == ReaderLayout::Webtoon {
                self.webtoon_scroll as _
            } else {
                0.0
            },
            percent,
            updated_at,
            completed: self.completed,
        }
    }

    fn webtoon_batch_start(&self) -> u32 {
        (self.page_index / WEBTOON_BATCH_SIZE) * WEBTOON_BATCH_SIZE
    }

    fn normalize_page_index(&mut self) {
        if self.preferences.layout == ReaderLayout::DoubleSpread {
            self.page_index = (self.page_index / 2) * 2;
        }
        self.page_index = self.page_index.min(self.page_count - 1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::library::SourceId;

    fn ids(source: &str) -> (WorkId, ChapterId) {
        let work = WorkId {
            source_id: SourceId(source.into()),
            remote_id: "work-42".into(),
        };
        let chapter = ChapterId {
            work_id: work.clone(),
            remote_id: "chapter-7".into(),
        };
        (work, chapter)
    }

    #[test]
    fn restores_progress_only_for_the_exact_source_work_and_chapter() {
        let (work, chapter) = ids("source-a");
        let saved = ReadingProgress {
            chapter_id: chapter.clone(),
            page_index: 8,
            scroll_offset: 0.0,
            percent: 0.4,
            updated_at: 100,
            completed: false,
        };
        let session = ReaderSession::open(
            work.clone(),
            chapter,
            20,
            ReaderPreferences::default(),
            Some(&saved),
        )
        .unwrap();
        assert_eq!(session.page_index(), 8);

        let (_, other_chapter) = ids("source-b");
        let session = ReaderSession::open(
            work,
            other_chapter,
            20,
            ReaderPreferences::default(),
            Some(&saved),
        )
        .unwrap();
        assert_eq!(session.page_index(), 0);
    }

    #[test]
    fn double_spread_navigation_never_skips_or_duplicates_the_last_page() {
        let (work, chapter) = ids("source-a");
        let mut preferences = ReaderPreferences::default();
        preferences.layout = ReaderLayout::DoubleSpread;
        preferences.direction = ReadingDirection::RightToLeft;
        let mut session = ReaderSession::open(work, chapter, 5, preferences, None).unwrap();

        assert_eq!(session.visible_pages(), vec![1, 0]);
        assert!(session.next());
        assert_eq!(session.visible_pages(), vec![3, 2]);
        assert!(session.next());
        assert_eq!(session.visible_pages(), vec![4]);
        assert!(!session.next());
    }

    #[test]
    fn webtoon_batches_do_not_auto_complete_and_progress_is_scroll_based() {
        let (work, chapter) = ids("source-a");
        let mut preferences = ReaderPreferences::default();
        preferences.layout = ReaderLayout::Webtoon;
        let mut session = ReaderSession::open(work, chapter, 12, preferences, None).unwrap();

        assert_eq!(session.visible_pages(), vec![0, 1, 2, 3, 4]);
        session.set_webtoon_scroll(0.5).unwrap();
        assert!((session.progress(200).percent - 0.2083).abs() < 0.001);
        assert!(session.next());
        assert_eq!(session.visible_pages(), vec![5, 6, 7, 8, 9]);
        assert!(session.next());
        assert_eq!(session.visible_pages(), vec![10, 11]);
        assert!(!session.is_completed());
        session.finish_chapter();
        assert!(session.is_completed());
        assert_eq!(session.progress(300).percent, 1.0);
    }

    #[test]
    fn single_page_navigation_resumes_and_clamps_progress() {
        let (work, chapter) = ids("source-a");
        let saved = ReadingProgress {
            chapter_id: chapter.clone(),
            page_index: 2,
            scroll_offset: 0.0,
            percent: 0.5,
            updated_at: 100,
            completed: false,
        };
        let mut session = ReaderSession::open(
            work,
            chapter,
            4,
            ReaderPreferences::default(),
            Some(&saved),
        ).unwrap();

        assert_eq!(session.page_index(), 2);
        assert!(session.next());
        assert!(!session.next());
        assert_eq!(session.progress(300).percent, 1.0);
        assert!(!session.is_completed());
    }

    #[test]
    fn reader_rejects_empty_chapters_mismatched_work_and_invalid_preferences() {
        let (work, chapter) = ids("source-a");
        assert!(matches!(
            ReaderSession::open(work.clone(), chapter.clone(), 0, ReaderPreferences::default(), None),
            Err(ReaderError::EmptyChapter)
        ));
        let (_, other_chapter) = ids("source-b");
        assert!(matches!(
            ReaderSession::open(work.clone(), other_chapter, 1, ReaderPreferences::default(), None),
            Err(ReaderError::WorkMismatch)
        ));
        let mut preferences = ReaderPreferences::default();
        preferences.e_ink_tones = 3;
        assert!(preferences.validate().is_err());
    }
}
