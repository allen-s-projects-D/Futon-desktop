//! User-controlled, local-first content safety.
//!
//! Source ratings and tags can be evaluated without image inference. When a user
//! enables model-based image blocks, missing/failed local inference fails closed.
//! Detectors receive image bytes only in-process; this module has no network client.

use crate::library::ContentRating;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::sync::Arc;
use tokio::sync::RwLock;

const MAX_DETECTOR_IMAGE_BYTES: usize = 20 * 1024 * 1024;
const MAX_BLOCKED_TAGS: usize = 256;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ContentCategory {
    Suggestive,
    Nudity,
    Sexual,
    ExplicitSexual,
    Violence,
    Gore,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct ModerationProfile {
    pub blocked_categories: Vec<ContentCategory>,
    pub blocked_source_tags: Vec<String>,
    pub minimum_confidence: f32,
    pub maximum_source_rating: ContentRating,
    pub block_unknown_ratings: bool,
    pub enabled: bool,
}

impl Default for ModerationProfile {
    fn default() -> Self {
        Self {
            blocked_categories: Vec::new(),
            blocked_source_tags: Vec::new(),
            minimum_confidence: 0.85,
            maximum_source_rating: ContentRating::Explicit,
            block_unknown_ratings: false,
            enabled: true,
        }
    }
}

impl ModerationProfile {
    pub fn validate(&self) -> Result<(), DetectionError> {
        if !self.minimum_confidence.is_finite()
            || !(0.0..=1.0).contains(&self.minimum_confidence)
        {
            return Err(DetectionError::InvalidPolicy(
                "minimum confidence must be a finite value between 0 and 1".into(),
            ));
        }
        if self.blocked_source_tags.len() > MAX_BLOCKED_TAGS
            || self.blocked_source_tags.iter().any(|tag| {
                tag.trim().is_empty() || tag.len() > 128
            })
        {
            return Err(DetectionError::InvalidPolicy(
                "blocked source tags must contain 1–128 characters, with at most 256 tags".into(),
            ));
        }
        Ok(())
    }

    pub fn evaluate(&self, assessment: &ContentAssessment) -> PolicyDecision {
        if !self.enabled {
            return PolicyDecision {
                allowed: true,
                reasons: Vec::new(),
            };
        }

        let mut reasons = Vec::new();
        match &assessment.source_rating {
            Some(ContentRating::Unknown) | None if self.block_unknown_ratings => {
                reasons.push(BlockReason::UnknownRating);
            }
            Some(rating) if rating_rank(rating) > rating_rank(&self.maximum_source_rating) => {
                reasons.push(BlockReason::SourceRating(rating.clone()));
            }
            _ => {}
        }

        for blocked_tag in &self.blocked_source_tags {
            if assessment.source_tags.iter().any(|tag| {
                tag.trim().eq_ignore_ascii_case(blocked_tag.trim())
            }) {
                reasons.push(BlockReason::BlockedSourceTag(blocked_tag.clone()));
            }
        }

        let threshold = if self.minimum_confidence.is_finite() {
            self.minimum_confidence.clamp(0.0, 1.0)
        } else {
            1.0
        };
        for category in &self.blocked_categories {
            if assessment
                .model_scores
                .get(category)
                .is_some_and(|score| score.is_finite() && *score >= threshold)
            {
                reasons.push(BlockReason::DetectedCategory(*category));
            }
        }

        PolicyDecision {
            allowed: reasons.is_empty(),
            reasons,
        }
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct ContentAssessment {
    pub source_rating: Option<ContentRating>,
    pub model_scores: BTreeMap<ContentCategory, f32>,
    pub source_tags: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum BlockReason {
    SourceRating(ContentRating),
    UnknownRating,
    BlockedSourceTag(String),
    DetectedCategory(ContentCategory),
    LocalModelUnavailable,
    LocalModelFailed,
    ImageTooLarge,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PolicyDecision {
    pub allowed: bool,
    pub reasons: Vec<BlockReason>,
}

/// In-process local detector. Implementations must not upload image bytes, identifiers,
/// metadata, or reading history. Model loading/decoding belongs behind this interface.
pub trait LocalContentDetector: Send + Sync {
    fn model_id(&self) -> &'static str;
    fn assess_image(&self, encoded_image: &[u8]) -> Result<ContentAssessment, DetectionError>;
}

#[derive(Debug, thiserror::Error)]
pub enum DetectionError {
    #[error("image exceeds the detector input limit")]
    ImageTooLarge,
    #[error("no local classifier model is installed")]
    ModelUnavailable,
    #[error("content policy is invalid: {0}")]
    InvalidPolicy(String),
    #[error("local classifier failed: {0}")]
    Inference(String),
}

#[derive(Clone)]
pub struct ContentSafetyService {
    profile: Arc<RwLock<ModerationProfile>>,
    detector: Option<Arc<dyn LocalContentDetector>>,
}

impl ContentSafetyService {
    pub fn new(
        profile: ModerationProfile,
        detector: Option<Arc<dyn LocalContentDetector>>,
    ) -> Result<Self, DetectionError> {
        profile.validate()?;
        Ok(Self {
            profile: Arc::new(RwLock::new(profile)),
            detector,
        })
    }

    pub async fn profile(&self) -> ModerationProfile {
        self.profile.read().await.clone()
    }

    pub async fn update_profile(
        &self,
        profile: ModerationProfile,
    ) -> Result<(), DetectionError> {
        profile.validate()?;
        *self.profile.write().await = profile;
        Ok(())
    }

    pub async fn evaluate_source(
        &self,
        assessment: &ContentAssessment,
    ) -> PolicyDecision {
        self.profile.read().await.evaluate(assessment)
    }

    /// Evaluates provider metadata plus a locally classified page/cover image.
    /// Enabling image-category blocks without an installed model blocks the image
    /// instead of silently treating the missing model as a clean result.
    pub async fn evaluate_image(
        &self,
        encoded_image: Vec<u8>,
        source_assessment: &ContentAssessment,
    ) -> PolicyDecision {
        let profile = self.profile.read().await.clone();
        if !profile.enabled {
            return profile.evaluate(source_assessment);
        }

        if encoded_image.len() > MAX_DETECTOR_IMAGE_BYTES {
            return PolicyDecision {
                allowed: false,
                reasons: vec![BlockReason::ImageTooLarge],
            };
        }

        if profile.blocked_categories.is_empty() {
            return profile.evaluate(source_assessment);
        }

        let Some(detector) = self.detector.clone() else {
            return PolicyDecision {
                allowed: false,
                reasons: vec![BlockReason::LocalModelUnavailable],
            };
        };

        let inference = tokio::task::spawn_blocking(move || {
            detector.assess_image(&encoded_image)
        })
        .await;

        let mut image_assessment = match inference {
            Ok(Ok(assessment)) => assessment,
            Ok(Err(DetectionError::ImageTooLarge)) => {
                return PolicyDecision {
                    allowed: false,
                    reasons: vec![BlockReason::ImageTooLarge],
                };
            }
            Ok(Err(_)) | Err(_) => {
                return PolicyDecision {
                    allowed: false,
                    reasons: vec![BlockReason::LocalModelFailed],
                };
            }
        };

        if image_assessment.source_rating.is_none() {
            image_assessment.source_rating = source_assessment.source_rating.clone();
        }
        image_assessment.source_tags.extend(source_assessment.source_tags.iter().cloned());
        for (category, score) in &source_assessment.model_scores {
            image_assessment.model_scores.entry(*category).or_insert(*score);
        }
        profile.evaluate(&image_assessment)
    }
}

fn rating_rank(rating: &ContentRating) -> u8 {
    match rating {
        ContentRating::Unknown => 0,
        ContentRating::Everyone => 1,
        ContentRating::Teen => 2,
        ContentRating::Mature => 3,
        ContentRating::Explicit => 4,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct FixedDetector {
        assessment: ContentAssessment,
        fail: bool,
    }

    impl LocalContentDetector for FixedDetector {
        fn model_id(&self) -> &'static str {
            "test-local-model"
        }

        fn assess_image(&self, encoded_image: &[u8]) -> Result<ContentAssessment, DetectionError> {
            if encoded_image.len() > MAX_DETECTOR_IMAGE_BYTES {
                return Err(DetectionError::ImageTooLarge);
            }
            if self.fail {
                return Err(DetectionError::Inference("test failure".into()));
            }
            Ok(self.assessment.clone())
        }
    }

    #[test]
    fn source_tags_and_ratings_are_filtered_independently() {
        let profile = ModerationProfile {
            maximum_source_rating: ContentRating::Teen,
            blocked_source_tags: vec!["incest".into()],
            ..ModerationProfile::default()
        };
        let assessment = ContentAssessment {
            source_rating: Some(ContentRating::Mature),
            source_tags: vec!["INCest".into()],
            ..Default::default()
        };
        let decision = profile.evaluate(&assessment);
        assert!(!decision.allowed);
        assert!(decision.reasons.contains(&BlockReason::SourceRating(ContentRating::Mature)));
        assert!(decision.reasons.contains(&BlockReason::BlockedSourceTag("incest".into())));
    }

    #[test]
    fn categories_are_only_blocked_when_the_user_selects_them() {
        let assessment = ContentAssessment {
            model_scores: [(ContentCategory::Nudity, 0.97)].into(),
            ..Default::default()
        };
        assert!(ModerationProfile::default().evaluate(&assessment).allowed);

        let profile = ModerationProfile {
            blocked_categories: vec![ContentCategory::Nudity],
            ..ModerationProfile::default()
        };
        assert!(!profile.evaluate(&assessment).allowed);
    }

    #[tokio::test]
    async fn configured_image_blocks_fail_closed_without_a_local_model() {
        let service = ContentSafetyService::new(
            ModerationProfile {
                blocked_categories: vec![ContentCategory::Nudity],
                ..ModerationProfile::default()
            },
            None,
        )
        .unwrap();
        let decision = service.evaluate_image(vec![1, 2, 3], &ContentAssessment::default()).await;
        assert_eq!(decision.reasons, vec![BlockReason::LocalModelUnavailable]);
    }

    #[tokio::test]
    async fn local_inference_scores_are_applied_to_the_user_policy() {
        let detector = Arc::new(FixedDetector {
            assessment: ContentAssessment {
                model_scores: [(ContentCategory::Nudity, 0.96)].into(),
                ..Default::default()
            },
            fail: false,
        });
        let service = ContentSafetyService::new(
            ModerationProfile {
                blocked_categories: vec![ContentCategory::Nudity],
                ..ModerationProfile::default()
            },
            Some(detector),
        )
        .unwrap();
        let decision = service.evaluate_image(vec![1, 2, 3], &ContentAssessment::default()).await;
        assert_eq!(
            decision.reasons,
            vec![BlockReason::DetectedCategory(ContentCategory::Nudity)]
        );
    }

    #[tokio::test]
    async fn classifier_failure_is_not_treated_as_clean_content() {
        let detector = Arc::new(FixedDetector {
            assessment: ContentAssessment::default(),
            fail: true,
        });
        let service = ContentSafetyService::new(
            ModerationProfile {
                blocked_categories: vec![ContentCategory::ExplicitSexual],
                ..ModerationProfile::default()
            },
            Some(detector),
        )
        .unwrap();
        let decision = service.evaluate_image(vec![1, 2, 3], &ContentAssessment::default()).await;
        assert_eq!(decision.reasons, vec![BlockReason::LocalModelFailed]);
    }

    #[tokio::test]
    async fn disabling_the_policy_overrides_all_filter_rules() {
        let service = ContentSafetyService::new(
            ModerationProfile {
                enabled: false,
                blocked_categories: vec![ContentCategory::Gore],
                maximum_source_rating: ContentRating::Teen,
                block_unknown_ratings: true,
                ..ModerationProfile::default()
            },
            None,
        )
        .unwrap();
        let assessment = ContentAssessment {
            source_rating: Some(ContentRating::Explicit),
            source_tags: vec!["gore".into()],
            model_scores: [(ContentCategory::Gore, 1.0)].into(),
        };
        assert!(service.evaluate_image(vec![1, 2, 3], &assessment).await.allowed);
    }

    #[test]
    fn invalid_confidence_or_tags_are_rejected() {
        let invalid = ModerationProfile {
            minimum_confidence: f32::NAN,
            ..ModerationProfile::default()
        };
        assert!(invalid.validate().is_err());
        let invalid_tags = ModerationProfile {
            blocked_source_tags: vec![" ".into()],
            ..ModerationProfile::default()
        };
        assert!(invalid_tags.validate().is_err());
    }
}
