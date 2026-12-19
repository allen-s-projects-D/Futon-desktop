//! Forward-compatible Futon vault document.
//!
//! All unrecognized sections are retained as JSON values so a desktop sync cannot
//! accidentally erase phone-owned settings or records when it re-uploads a snapshot.

use crate::Result;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;

fn default_schema_version() -> u32 {
    1
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct VaultSnapshotDocument {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    #[serde(flatten)]
    sections: BTreeMap<String, Value>,
}

impl Default for VaultSnapshotDocument {
    fn default() -> Self {
        Self {
            schema_version: default_schema_version(),
            sections: BTreeMap::new(),
        }
    }
}

impl VaultSnapshotDocument {
    pub fn parse(json: &[u8]) -> Result<Self> {
        Ok(serde_json::from_slice(json)?)
    }

    pub fn to_json(&self) -> Result<Vec<u8>> {
        Ok(serde_json::to_vec(self)?)
    }

    pub fn section(&self, name: &str) -> Option<&Value> {
        self.sections.get(name)
    }

    pub fn set_section(&mut self, name: impl Into<String>, value: Value) {
        self.sections.insert(name.into(), value);
    }

    pub fn remove_section(&mut self, name: &str) -> Option<Value> {
        self.sections.remove(name)
    }

    pub fn sections(&self) -> &BTreeMap<String, Value> {
        &self.sections
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn unknown_phone_sections_survive_a_full_roundtrip() {
        let source = br#"{
            "schema_version": 1,
            "history": [],
            "favourites": [],
            "settings": {"reader_mode":"vertical","custom_phone_preference":true},
            "scrobbling": [{"provider":"anilist","token_ref":"opaque"}],
            "statistics": {"chapters_read":129},
            "saved_filters": [{"source":"source-x","filters":{"year":"2024"}}]
        }"#;

        let snapshot = VaultSnapshotDocument::parse(source).unwrap();
        let encoded = snapshot.to_json().unwrap();
        let restored = VaultSnapshotDocument::parse(&encoded).unwrap();

        assert_eq!(snapshot, restored);
        assert_eq!(restored.section("settings").unwrap()["custom_phone_preference"], true);
        assert_eq!(restored.section("scrobbling").unwrap()[0]["provider"], "anilist");
        assert_eq!(restored.section("statistics").unwrap()["chapters_read"], 129);
    }

    #[test]
    fn updating_a_desktop_section_does_not_drop_phone_owned_data() {
        let mut snapshot = VaultSnapshotDocument::parse(
            br#"{"schema_version":1,"history":[],"sources":{"phone_only":true}}"#,
        ).unwrap();

        snapshot.set_section("history", json!([{"manga_id":42,"page":9}]));

        assert_eq!(snapshot.section("history").unwrap()[0]["page"], 9);
        assert_eq!(snapshot.section("sources").unwrap()["phone_only"], true);
    }
}
