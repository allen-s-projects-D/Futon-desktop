//! User-controlled content policy. A local detector supplies scores; this module
//! does not claim that an uninstalled model can detect every image.

use crate::library::ContentRating;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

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
pub struct ModerationProfile {
    pub blocked_categories: Vec<ContentCategory>,
    pub minimum_confidence: f32,
    pub maximum_source_rating: ContentRating,
    pub block_unknown_ratings: bool,
    pub enabled: bool,
}

impl Default for ModerationProfile {
    fn default() -> Self {
        Self {
            blocked_categories: Vec::new(),
            minimum_confidence: 0.85,
            maximum_source_rating: ContentRating::Explicit,
            block_unknown_ratings: false,
            enabled: true,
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
    DetectedCategory(ContentCategory),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PolicyDecision {
    pub allowed: bool,
    pub reasons: Vec<BlockReason>,
}

impl ModerationProfile {
    pub fn evaluate(&self, assessment: &ContentAssessment) -> PolicyDecision {
        if !self.enabled {
            return PolicyDecision { allowed: true, reasons: Vec::new() };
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

        let threshold = self.minimum_confidence.clamp(0.0, 1.0);
        for category in &self.blocked_categories {
            if assessment.model_scores.get(category)
                .is_some_and(|score| score.is_finite() && *score >= threshold)
            {
                reasons.push(BlockReason::DetectedCategory(*category));
            }
        }
        PolicyDecision { allowed: reasons.is_empty(), reasons }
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

/// Future local inference backend. Implementations must not upload page images.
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
    #[error("local classifier failed: {0}")]
    Inference(String),
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn categories_are_only_blocked_when_user_enables_them() {
        let assessment = ContentAssessment {
            model_scores: [(ContentCategory::Nudity, 0.97)].into(),
            ..Default::default()
        };
        assert!(ModerationProfile::default().evaluate(&assessment).allowed);

        let profile = ModerationProfile {
            blocked_categories: vec![ContentCategory::Nudity],
            ..ModerationProfile::default()
        };
        let decision = profile.evaluate(&assessment);
        assert!(!decision.allowed);
        assert_eq!(decision.reasons, vec![BlockReason::DetectedCategory(ContentCategory::Nudity)]);
    }

    #[test]
    fn provider_rating_and_unknown_rating_policies_are_independent() {
        let profile = ModerationProfile {
            maximum_source_rating: ContentRating::Teen,
            block_unknown_ratings: true,
            ..ModerationProfile::default()
        };
        let mature = ContentAssessment {
            source_rating: Some(ContentRating::Mature),
            ..Default::default()
        };
        assert!(!profile.evaluate(&mature).allowed);
        assert!(!profile.evaluate(&ContentAssessment::default()).allowed);
    }

    #[test]
    fn disabling_policy_allows_all_content() {
        let profile = ModerationProfile {
            enabled: false,
            blocked_categories: vec![ContentCategory::Gore],
            maximum_source_rating: ContentRating::Teen,
            ..ModerationProfile::default()
        };
        let assessment = ContentAssessment {
            source_rating: Some(ContentRating::Explicit),
            model_scores: [(ContentCategory::Gore, 1.0)].into(),
            source_tags: Vec::new(),
        };
        assert!(profile.evaluate(&assessment).allowed);
    }
}
