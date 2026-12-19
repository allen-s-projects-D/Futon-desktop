//! Futon-compatible granular record sync and snapshot reconciliation.
//!
//! Wire payloads intentionally remain JSON values. This preserves fields added by
//! Android versions that Kon has not learned to render, while the typed apply/merge
//! rules protect history, categories, favorites, and bookmarks from stale overwrites.

use crate::sync::account::SyncSession;
use crate::sync::api::{
    SyncApiClient, SyncPostItemsRequest, SyncVaultItem, SyncVaultItemUpsert,
};
use crate::sync::crypto::SyncCrypto;
use crate::sync::snapshot::VaultSnapshotDocument;
use crate::{KonError, Result};
use serde_json::{Map, Value, json};
use std::collections::BTreeSet;
use std::time::{SystemTime, UNIX_EPOCH};
use zeroize::Zeroizing;

const MAX_PULL_PAGES: usize = 100;
const MAX_ITEMS_BATCH_BYTES: usize = 1_500_000;
const ITEMS_PAGE_SIZE: u32 = 500;

#[derive(Clone, Debug)]
pub struct SyncTombstone {
    pub id: String,
    pub deleted_at: i64,
    pub payload: Value,
}

#[derive(Clone, Debug)]
pub struct GranularSyncResult {
    pub document: VaultSnapshotDocument,
    pub server_timestamp: i64,
    pub last_local_push_timestamp: i64,
    pub known_bookmark_ids: BTreeSet<String>,
    pub items_pulled: usize,
    pub items_pushed: usize,
    /// Unknown payload types are retained verbatim so the caller can store their
    /// encrypted envelopes in the encrypted local database for future versions.
    pub opaque_items: Vec<SyncVaultItem>,
    pub acknowledged_tombstones: BTreeSet<String>,
}

#[derive(Clone)]
pub struct SyncGranularRepository {
    api: SyncApiClient,
}

impl SyncGranularRepository {
    pub fn new(api: SyncApiClient) -> Self {
        Self { api }
    }

    pub async fn sync(
        &self,
        session: &SyncSession,
        local_document: &VaultSnapshotDocument,
        since_timestamp: i64,
        last_local_push_timestamp: i64,
        known_bookmark_ids: &BTreeSet<String>,
        tombstones: &[SyncTombstone],
    ) -> Result<GranularSyncResult> {
        let mut pulled = Vec::new();
        let mut server_timestamp = since_timestamp.max(0);
        let mut cursor: Option<String> = None;
        let mut page_count = 0_usize;

        loop {
            let page = self
                .api
                .get_items(
                    &session.server_url,
                    session.access_token(),
                    (since_timestamp > 0).then_some(since_timestamp),
                    Some(ITEMS_PAGE_SIZE),
                    cursor.as_deref(),
                )
                .await?;

            pulled.extend(page.items);
            server_timestamp = server_timestamp.max(page.server_timestamp);

            if !page.has_more {
                break;
            }
            let next_cursor = page
                .next_cursor
                .filter(|value| !value.trim().is_empty())
                .ok_or_else(|| {
                    KonError::InvalidEncryptedData(
                        "sync server indicated more items without providing a cursor".into(),
                    )
                })?;
            page_count += 1;
            if page_count >= MAX_PULL_PAGES {
                return Err(KonError::InvalidConfiguration(format!(
                    "granular sync exceeded the {MAX_PULL_PAGES}-page safety limit"
                )));
            }
            cursor = Some(next_cursor);
        }

        let items_pulled = pulled.len();
        let mut decoded = Vec::with_capacity(pulled.len());
        let mut opaque_items = Vec::new();

        for item in pulled {
            if item
                .user_id
                .as_deref()
                .is_some_and(|user_id| user_id != session.user_id)
            {
                return Err(KonError::InvalidEncryptedData(
                    "sync server returned a record belonging to a different account".into(),
                ));
            }

            let plaintext = Zeroizing::new(SyncCrypto::decrypt_item(
                session.vault_key(),
                &session.user_id,
                &item.id,
                &item.encrypted_payload,
            )?);
            let payload: Value = serde_json::from_slice(&plaintext)?;
            match payload.get("type").and_then(Value::as_str) {
                Some("category" | "history" | "favourite" | "bookmark" | "bookmark_tombstone") => {
                    decoded.push((item, payload));
                }
                _ => opaque_items.push(item),
            }
        }

        // Categories must be applied before favorites so their sync_id references resolve.
        decoded.sort_by_key(|(_, payload)| payload_order(payload));
        let mut working = local_document.clone();
        for (item, payload) in decoded {
            apply_remote_payload(&mut working, &item, &payload)?;
        }

        let push_start_timestamp = now_millis()?;
        let (outgoing, current_bookmark_ids) = build_upserts(
            &working,
            &session.user_id,
            session.vault_key(),
            last_local_push_timestamp,
            last_local_push_timestamp <= 0,
            tombstones,
            known_bookmark_ids,
            push_start_timestamp,
        )?;

        let tombstone_ids = tombstones.iter().map(|item| item.id.as_str()).collect::<BTreeSet<_>>();
        let mut acknowledged_tombstones = BTreeSet::new();
        let mut items_pushed = 0_usize;
        for batch in chunk_upserts(outgoing)? {
            let response = self
                .api
                .post_items(
                    &session.server_url,
                    session.access_token(),
                    &SyncPostItemsRequest { items: batch.clone() },
                )
                .await?;
            let acknowledged = response
                .synced
                .iter()
                .map(|item| item.id.as_str())
                .collect::<BTreeSet<_>>();
            let missing = batch
                .iter()
                .filter(|item| !acknowledged.contains(item.id.as_str()))
                .map(|item| item.id.as_str())
                .collect::<Vec<_>>();
            if !missing.is_empty() {
                return Err(KonError::InvalidConfiguration(format!(
                    "sync server did not acknowledge {} granular item(s); the local push cursor was not advanced",
                    missing.len()
                )));
            }
            for id in &acknowledged {
                if tombstone_ids.contains(id) {
                    acknowledged_tombstones.insert((*id).to_owned());
                }
            }
            items_pushed += batch.len();
            server_timestamp = server_timestamp.max(response.server_timestamp);
        }

        Ok(GranularSyncResult {
            document: working,
            server_timestamp,
            last_local_push_timestamp: push_start_timestamp,
            known_bookmark_ids: current_bookmark_ids,
            items_pulled,
            items_pushed,
            opaque_items,
            acknowledged_tombstones,
        })
    }
}

fn payload_order(payload: &Value) -> u8 {
    match string_field(payload, "type").as_deref() {
        Some("category") => 0,
        Some("history") => 1,
        Some("favourite") => 2,
        Some("bookmark" | "bookmark_tombstone") => 3,
        _ => 4,
    }
}

pub fn apply_remote_payload(
    document: &mut VaultSnapshotDocument,
    item: &SyncVaultItem,
    payload: &Value,
) -> Result<bool> {
    let kind = string_field(payload, "type");
    let Some(kind) = kind else {
        return Ok(false);
    };
    let deleted_at = (item.deleted_at.unwrap_or(0))
        .max(number_field(payload, "deleted_at").unwrap_or(0));
    match kind.as_str() {
        "category" => apply_category(document, item, payload, deleted_at),
        "history" => apply_history(document, payload, deleted_at),
        "favourite" => apply_favourite(document, item, payload, deleted_at),
        "bookmark" => apply_bookmark(document, payload, deleted_at),
        "bookmark_tombstone" => apply_bookmark_tombstone(document, payload, deleted_at),
        _ => Ok(false),
    }
}

fn apply_category(
    document: &mut VaultSnapshotDocument,
    item: &SyncVaultItem,
    payload: &Value,
    deleted_at: i64,
) -> Result<bool> {
    let category = payload
        .get("category")
        .and_then(Value::as_object)
        .ok_or_else(|| invalid_payload("category record has no category object"))?;
    let sync_id = string_field_value(category, "sync_id")
        .or_else(|| item.id.strip_prefix("category:").map(ToOwned::to_owned))
        .ok_or_else(|| invalid_payload("category record has no sync_id"))?;

    let mut categories = array_section(document, "categories");
    let old = categories
        .iter()
        .find(|entry| category_sync_id(entry).as_deref() == Some(sync_id.as_str()));
    let old_time = old.map(category_timestamp).unwrap_or(-1);
    let remote_time = number_field_value(category, "updated_at")
        .unwrap_or(0)
        .max(number_field(payload, "updated_at").unwrap_or(0))
        .max(deleted_at);
    if remote_time < old_time {
        return Ok(false);
    }

    categories.retain(|entry| category_sync_id(entry).as_deref() != Some(sync_id.as_str()));
    if deleted_at == 0 {
        let mut normalized = Value::Object(category.clone());
        if !normalized
            .as_object()
            .is_some_and(|value| value.contains_key("sync_id"))
        {
            normalized
                .as_object_mut()
                .expect("normalized category is an object")
                .insert("sync_id".into(), Value::String(sync_id));
        }
        categories.push(normalized);
    }
    document.set_section("categories", Value::Array(categories));
    Ok(true)
}

fn apply_history(
    document: &mut VaultSnapshotDocument,
    payload: &Value,
    deleted_at: i64,
) -> Result<bool> {
    let history = payload
        .get("history")
        .and_then(Value::as_object)
        .ok_or_else(|| invalid_payload("history record has no history object"))?;
    let manga_id = number_field_value(history, "manga_id")
        .ok_or_else(|| invalid_payload("history record is missing manga_id"))?;

    let mut history_rows = array_section(document, "history");
    let old = history_rows
        .iter()
        .find(|entry| number_field(entry, "manga_id") == Some(manga_id));
    let old_time = old.map(history_timestamp).unwrap_or(-1);
    let remote_time = number_field_value(history, "updated_at")
        .unwrap_or(0)
        .max(deleted_at);
    if remote_time < old_time {
        return Ok(false);
    }

    history_rows.retain(|entry| number_field(entry, "manga_id") != Some(manga_id));
    if deleted_at == 0 {
        history_rows.push(Value::Object(history.clone()));
    }
    document.set_section("history", Value::Array(history_rows));
    Ok(true)
}

fn apply_favourite(
    document: &mut VaultSnapshotDocument,
    item: &SyncVaultItem,
    payload: &Value,
    deleted_at: i64,
) -> Result<bool> {
    let favourite = payload
        .get("favourite")
        .and_then(Value::as_object)
        .ok_or_else(|| invalid_payload("favorite record has no favourite object"))?;
    let manga_id = number_field_value(favourite, "manga_id")
        .ok_or_else(|| invalid_payload("favorite record is missing manga_id"))?;
    let category_sync_id = string_field(payload, "category_sync_id")
        .or_else(|| string_field_value(favourite, "category_sync_id"))
        .or_else(|| item.id.rsplit(':').next().map(ToOwned::to_owned))
        .filter(|value| !value.is_empty())
        .ok_or_else(|| invalid_payload("favorite record is missing its category ID"))?;

    let categories = array_section(document, "categories");
    if deleted_at == 0 {
        let active_category = categories.iter().any(|category| {
            category_sync_id_of(category)
                .or_else(|| number_field(category, "category_id").map(|id| id.to_string()))
                .as_deref()
                == Some(category_sync_id.as_str())
                && number_field(category, "deleted_at").unwrap_or(0) == 0
        });
        if !active_category {
            return Ok(false);
        }
    }

    let mut normalized = Value::Object(favourite.clone());
    normalized
        .as_object_mut()
        .expect("normalized favorite is an object")
        .entry("category_sync_id".into())
        .or_insert_with(|| Value::String(category_sync_id.clone()));

    let mut favourites = array_section(document, "favourites");
    let old = favourites.iter().find(|entry| {
        number_field(entry, "manga_id") == Some(manga_id)
            && favorite_category_id(entry).as_deref() == Some(category_sync_id.as_str())
    });
    let old_time = old.map(favourite_timestamp).unwrap_or(-1);
    let remote_time = number_field_value(favourite, "created_at")
        .unwrap_or(0)
        .max(number_field_value(favourite, "updated_at").unwrap_or(0))
        .max(item.updated_at)
        .max(deleted_at);
    if remote_time < old_time {
        return Ok(false);
    }

    favourites.retain(|entry| {
        !(number_field(entry, "manga_id") == Some(manga_id)
            && favorite_category_id(entry).as_deref() == Some(category_sync_id.as_str()))
    });
    if deleted_at == 0 {
        favourites.push(normalized);
    }
    document.set_section("favourites", Value::Array(favourites));
    Ok(true)
}

fn apply_bookmark(
    document: &mut VaultSnapshotDocument,
    payload: &Value,
    deleted_at: i64,
) -> Result<bool> {
    let bookmark = payload
        .get("bookmark")
        .and_then(Value::as_object)
        .ok_or_else(|| invalid_payload("bookmark record has no bookmark object"))?;
    let manga = payload
        .get("manga")
        .and_then(Value::as_object)
        .ok_or_else(|| invalid_payload("bookmark record has no manga object"))?;
    let manga_id = number_field_value(manga, "id")
        .or_else(|| number_field_value(bookmark, "manga_id"))
        .ok_or_else(|| invalid_payload("bookmark record is missing manga ID"))?;
    let page_id = number_field_value(bookmark, "page_id")
        .ok_or_else(|| invalid_payload("bookmark record is missing page_id"))?;

    let mut groups = array_section(document, "bookmarks");
    let group_index = groups
        .iter()
        .position(|group| number_field(group.get("manga").unwrap_or(&Value::Null), "id") == Some(manga_id));
    let old_group = group_index.and_then(|index| groups.get(index)).cloned();
    let existing_bookmarks = old_group
        .as_ref()
        .map(|group| array_field(group, "bookmarks"))
        .unwrap_or_default();
    let old_bookmark = existing_bookmarks
        .iter()
        .find(|entry| number_field(entry, "page_id") == Some(page_id));
    let old_time = old_bookmark
        .map(|entry| number_field(entry, "created_at").unwrap_or(0)
            .max(number_field(entry, "deleted_at").unwrap_or(0)))
        .unwrap_or(0);
    let remote_time = number_field_value(bookmark, "created_at")
        .unwrap_or(0)
        .max(deleted_at);
    if remote_time < old_time {
        return Ok(false);
    }

    let mut updated_bookmarks = existing_bookmarks;
    updated_bookmarks.retain(|entry| number_field(entry, "page_id") != Some(page_id));
    if deleted_at == 0 {
        updated_bookmarks.push(Value::Object(bookmark.clone()));
    }

    if updated_bookmarks.is_empty() {
        if let Some(index) = group_index {
            groups.remove(index);
        }
    } else {
        let old_tags = old_group
            .as_ref()
            .map(|group| array_field(group, "tags"))
            .unwrap_or_default();
        let remote_tags = array_field(payload, "tags");
        let merged_tags = merge_array(&old_tags, &remote_tags, "id", None, None, None, None, None);
        let mut normalized_manga = Value::Object(manga.clone());
        if let Some(map) = normalized_manga.as_object_mut() {
            map.insert("tags".into(), Value::Array(Vec::new()));
        }
        let group = json!({
            "manga": normalized_manga,
            "tags": merged_tags,
            "bookmarks": updated_bookmarks
        });
        match group_index {
            Some(index) => groups[index] = group,
            None => groups.push(group),
        }
    }

    document.set_section("bookmarks", Value::Array(groups));
    Ok(true)
}

fn apply_bookmark_tombstone(
    document: &mut VaultSnapshotDocument,
    payload: &Value,
    deleted_at: i64,
) -> Result<bool> {
    let manga_id = number_field(payload, "manga_id")
        .ok_or_else(|| invalid_payload("bookmark tombstone is missing manga_id"))?;
    let page_id = number_field(payload, "page_id")
        .ok_or_else(|| invalid_payload("bookmark tombstone is missing page_id"))?;

    let mut groups = array_section(document, "bookmarks");
    let Some(group_index) = groups.iter().position(|group| {
        number_field(group.get("manga").unwrap_or(&Value::Null), "id") == Some(manga_id)
    }) else {
        return Ok(false);
    };
    let mut group = groups[group_index].clone();
    let bookmarks = array_field(&group, "bookmarks");
    let current = bookmarks
        .iter()
        .find(|entry| number_field(entry, "page_id") == Some(page_id));
    if current.is_some_and(|entry| number_field(entry, "created_at").unwrap_or(0) > deleted_at) {
        return Ok(false);
    }

    let remaining = bookmarks
        .into_iter()
        .filter(|entry| number_field(entry, "page_id") != Some(page_id))
        .collect::<Vec<_>>();
    if remaining.is_empty() {
        groups.remove(group_index);
    } else if let Some(map) = group.as_object_mut() {
        map.insert("bookmarks".into(), Value::Array(remaining));
        groups[group_index] = group;
    }
    document.set_section("bookmarks", Value::Array(groups));
    Ok(true)
}

pub fn merge_snapshots(
    remote: &VaultSnapshotDocument,
    local: &VaultSnapshotDocument,
    local_changes_since_timestamp: i64,
) -> VaultSnapshotDocument {
    let mut merged = remote.clone();

    let local_history = changed_since(
        local.section("history"),
        local_changes_since_timestamp,
        "updated_at",
        None,
    );
    let local_categories = changed_since(
        local.section("categories"),
        local_changes_since_timestamp,
        "updated_at",
        Some("created_at"),
    );
    let local_favourites = changed_since(
        local.section("favourites"),
        local_changes_since_timestamp,
        "updated_at",
        Some("created_at"),
    );
    let local_bookmarks = changed_bookmarks_since(
        local.section("bookmarks"),
        local_changes_since_timestamp,
    );

    merged.set_section(
        "history",
        Value::Array(merge_array(
            &array_section(remote, "history"),
            &local_history,
            "manga_id",
            Some("updated_at"),
            None,
            None,
            None,
            None,
        )),
    );
    merged.set_section(
        "categories",
        Value::Array(merge_array(
            &array_section(remote, "categories"),
            &local_categories,
            "sync_id",
            Some("updated_at"),
            Some("created_at"),
            None,
            Some("category_id"),
            None,
        )),
    );
    merged.set_section(
        "favourites",
        Value::Array(merge_array(
            &array_section(remote, "favourites"),
            &local_favourites,
            "manga_id",
            Some("updated_at"),
            Some("created_at"),
            Some("category_sync_id"),
            None,
            Some("category_id"),
        )),
    );
    merged.set_section(
        "bookmarks",
        Value::Array(merge_bookmark_groups(
            &array_section(remote, "bookmarks"),
            &local_bookmarks,
        )),
    );

    // Preserve unknown sections from either client. For collisions, the remote copy
    // remains authoritative unless the caller has an explicit section-specific merge.
    for (name, value) in local.sections() {
        if merged.section(name).is_none() {
            merged.set_section(name.clone(), value.clone());
        }
    }
    merged
}

pub fn known_bookmark_ids(document: &VaultSnapshotDocument) -> BTreeSet<String> {
    let mut ids = BTreeSet::new();
    for group in array_section(document, "bookmarks") {
        let manga_id = number_field(group.get("manga").unwrap_or(&Value::Null), "id");
        let Some(manga_id) = manga_id else {
            continue;
        };
        for bookmark in array_field(&group, "bookmarks") {
            if let Some(page_id) = number_field(&bookmark, "page_id") {
                ids.insert(bookmark_id(manga_id, page_id));
            }
        }
    }
    ids
}

pub fn bookmark_id(manga_id: i64, page_id: i64) -> String {
    format!("bookmark:{manga_id}:{page_id}")
}

pub fn parse_bookmark_id(id: &str) -> Option<(i64, i64)> {
    let mut parts = id.split(':');
    if parts.next()? != "bookmark" {
        return None;
    }
    let manga_id = parts.next()?.parse().ok()?;
    let page_id = parts.next()?.parse().ok()?;
    if parts.next().is_some() {
        return None;
    }
    Some((manga_id, page_id))
}

pub fn build_upserts(
    document: &VaultSnapshotDocument,
    user_id: &str,
    vault_key: &[u8; 32],
    last_local_push_timestamp: i64,
    force_all: bool,
    tombstones: &[SyncTombstone],
    known_bookmarks: &BTreeSet<String>,
    now: i64,
) -> Result<(Vec<SyncVaultItemUpsert>, BTreeSet<String>)> {
    let mut result = std::collections::BTreeMap::<String, SyncVaultItemUpsert>::new();
    let mut add = |id: String, payload: Value, deleted_at: Option<i64>| -> Result<()> {
        let plaintext = Zeroizing::new(serde_json::to_vec(&payload)?);
        let encrypted_payload =
            SyncCrypto::encrypt_item(vault_key, user_id, &id, &plaintext)?;
        result.insert(
            id.clone(),
            SyncVaultItemUpsert {
                id,
                encrypted_payload,
                deleted_at,
            },
        );
        Ok(())
    };

    for category in array_section(document, "categories") {
        let Some(sync_id) = string_field(&category, "sync_id") else {
            continue;
        };
        let updated = number_field(&category, "updated_at")
            .unwrap_or(0)
            .max(number_field(&category, "created_at").unwrap_or(0));
        if force_all || updated >= last_local_push_timestamp {
            add(
                format!("category:{sync_id}"),
                json!({
                    "type": "category",
                    "category": category,
                    "updated_at": updated,
                    "deleted_at": 0
                }),
                None,
            )?;
        }
    }

    for history in array_section(document, "history") {
        let Some(manga_id) = number_field(&history, "manga_id") else {
            continue;
        };
        let updated = number_field(&history, "updated_at")
            .or_else(|| number_field(&history, "created_at"))
            .unwrap_or(0);
        if force_all || updated >= last_local_push_timestamp {
            add(
                format!("history:{manga_id}"),
                json!({ "type": "history", "history": history, "deleted_at": 0 }),
                None,
            )?;
        }
    }

    for favourite in array_section(document, "favourites") {
        let Some(manga_id) = number_field(&favourite, "manga_id") else {
            continue;
        };
        let Some(category_id) = favorite_category_id(&favourite) else {
            continue;
        };
        let updated = number_field(&favourite, "updated_at")
            .unwrap_or(0)
            .max(number_field(&favourite, "created_at").unwrap_or(0));
        if force_all || updated >= last_local_push_timestamp {
            add(
                format!("favourite:{manga_id}:{category_id}"),
                json!({
                    "type": "favourite",
                    "favourite": favourite,
                    "category_sync_id": category_id,
                    "deleted_at": 0
                }),
                None,
            )?;
        }
    }

    let current_bookmarks = known_bookmark_ids(document);
    for group in array_section(document, "bookmarks") {
        let Some(manga) = group.get("manga").and_then(Value::as_object) else {
            continue;
        };
        let Some(manga_id) = number_field_value(manga, "id") else {
            continue;
        };
        let tags = array_field(&group, "tags");
        for bookmark in array_field(&group, "bookmarks") {
            let Some(page_id) = number_field(&bookmark, "page_id") else {
                continue;
            };
            let id = bookmark_id(manga_id, page_id);
            let created = number_field(&bookmark, "created_at").unwrap_or(0);
            if force_all || created >= last_local_push_timestamp || !known_bookmarks.contains(&id) {
                let mut manga_without_tags = Value::Object(manga.clone());
                if let Some(map) = manga_without_tags.as_object_mut() {
                    map.insert("tags".into(), Value::Array(Vec::new()));
                }
                add(
                    id,
                    json!({
                        "type": "bookmark",
                        "manga": manga_without_tags,
                        "tags": tags,
                        "bookmark": bookmark,
                        "deleted_at": 0
                    }),
                    None,
                )?;
            }
        }
    }

    for removed_id in known_bookmarks.difference(&current_bookmarks) {
        if let Some((manga_id, page_id)) = parse_bookmark_id(removed_id) {
            add(
                removed_id.clone(),
                json!({
                    "type": "bookmark_tombstone",
                    "manga_id": manga_id,
                    "page_id": page_id,
                    "deleted_at": now
                }),
                Some(now),
            )?;
        }
    }

    for tombstone in tombstones {
        add(
            tombstone.id.clone(),
            tombstone.payload.clone(),
            Some(tombstone.deleted_at),
        )?;
    }

    drop(add);
    Ok((result.into_values().collect(), current_bookmarks))
}

fn chunk_upserts(items: Vec<SyncVaultItemUpsert>) -> Result<Vec<Vec<SyncVaultItemUpsert>>> {
    let mut batches: Vec<Vec<SyncVaultItemUpsert>> = Vec::new();
    let mut batch = Vec::new();
    let mut estimated_bytes = 64_usize;
    for item in items {
        let item_bytes = item.id.len() + item.encrypted_payload.len() + 80;
        if item_bytes > MAX_ITEMS_BATCH_BYTES {
            return Err(KonError::PayloadTooLarge {
                limit: MAX_ITEMS_BATCH_BYTES,
            });
        }
        if !batch.is_empty() && estimated_bytes + item_bytes > MAX_ITEMS_BATCH_BYTES {
            batches.push(std::mem::take(&mut batch));
            estimated_bytes = 64;
        }
        estimated_bytes += item_bytes;
        batch.push(item);
    }
    if !batch.is_empty() {
        batches.push(batch);
    }
    Ok(batches)
}

fn category_sync_id(value: &Value) -> Option<String> {
    string_field(value, "sync_id")
}

fn category_sync_id_of(value: &Value) -> Option<String> {
    string_field(value, "sync_id")
}

fn category_timestamp(value: &Value) -> i64 {
    number_field(value, "updated_at")
        .unwrap_or(0)
        .max(number_field(value, "deleted_at").unwrap_or(0))
}

fn history_timestamp(value: &Value) -> i64 {
    number_field(value, "updated_at")
        .unwrap_or(0)
        .max(number_field(value, "deleted_at").unwrap_or(0))
}

fn favourite_timestamp(value: &Value) -> i64 {
    number_field(value, "created_at")
        .unwrap_or(0)
        .max(number_field(value, "updated_at").unwrap_or(0))
        .max(number_field(value, "deleted_at").unwrap_or(0))
}

fn favorite_category_id(value: &Value) -> Option<String> {
    string_field(value, "category_sync_id")
        .or_else(|| number_field(value, "category_id").map(|id| id.to_string()))
}

fn changed_since(
    value: Option<&Value>,
    timestamp: i64,
    primary_time: &str,
    fallback_time: Option<&str>,
) -> Vec<Value> {
    value
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .filter(|entry| {
            number_field(entry, primary_time)
                .or_else(|| fallback_time.and_then(|field| number_field(entry, field)))
                .unwrap_or(0)
                >= timestamp
        })
        .cloned()
        .collect()
}

fn changed_bookmarks_since(value: Option<&Value>, timestamp: i64) -> Vec<Value> {
    value
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .filter_map(|group| {
            let mut updated_group = group.clone();
            let pages = array_field(group, "bookmarks")
                .into_iter()
                .filter(|page| number_field(page, "created_at").unwrap_or(0) >= timestamp)
                .collect::<Vec<_>>();
            if pages.is_empty() {
                return None;
            }
            updated_group
                .as_object_mut()?
                .insert("bookmarks".into(), Value::Array(pages));
            Some(updated_group)
        })
        .collect()
}

fn merge_bookmark_groups(remote: &[Value], local: &[Value]) -> Vec<Value> {
    let mut groups = std::collections::BTreeMap::<i64, Value>::new();
    for group in remote {
        if let Some(id) = number_field(group.get("manga").unwrap_or(&Value::Null), "id") {
            groups.insert(id, group.clone());
        }
    }
    for local_group in local {
        let Some(manga_id) = number_field(local_group.get("manga").unwrap_or(&Value::Null), "id") else {
            continue;
        };
        let Some(remote_group) = groups.get(&manga_id).cloned() else {
            groups.insert(manga_id, local_group.clone());
            continue;
        };
        let merged_bookmarks = merge_array(
            &array_field(&remote_group, "bookmarks"),
            &array_field(local_group, "bookmarks"),
            "page_id",
            Some("created_at"),
            None,
            None,
            None,
            None,
        );
        let merged_tags = merge_array(
            &array_field(&remote_group, "tags"),
            &array_field(local_group, "tags"),
            "id",
            None,
            None,
            None,
            None,
            None,
        );
        groups.insert(
            manga_id,
            json!({
                "manga": local_group.get("manga").or_else(|| remote_group.get("manga")),
                "tags": merged_tags,
                "bookmarks": merged_bookmarks
            }),
        );
    }
    groups
        .into_values()
        .filter(|group| !array_field(group, "bookmarks").is_empty())
        .collect()
}

fn merge_array(
    remote: &[Value],
    local: &[Value],
    primary_key: &str,
    timestamp_key: Option<&str>,
    fallback_timestamp_key: Option<&str>,
    secondary_key: Option<&str>,
    fallback_primary_key: Option<&str>,
    fallback_secondary_key: Option<&str>,
) -> Vec<Value> {
    fn record_key(
        value: &Value,
        primary_key: &str,
        fallback_primary_key: Option<&str>,
        secondary_key: Option<&str>,
        fallback_secondary_key: Option<&str>,
    ) -> Option<String> {
        let primary = string_field(value, primary_key)
            .or_else(|| number_field(value, primary_key).map(|id| id.to_string()))
            .or_else(|| {
                fallback_primary_key.and_then(|field| {
                    string_field(value, field)
                        .or_else(|| number_field(value, field).map(|id| id.to_string()))
                })
            })?;
        let secondary = secondary_key.and_then(|field| {
            string_field(value, field)
                .or_else(|| number_field(value, field).map(|id| id.to_string()))
                .or_else(|| {
                    fallback_secondary_key.and_then(|fallback| {
                        string_field(value, fallback)
                            .or_else(|| number_field(value, fallback).map(|id| id.to_string()))
                    })
                })
        });
        Some(secondary.map_or(primary.clone(), |secondary| format!("{primary}:{secondary}")))
    }

    let mut records = std::collections::BTreeMap::<String, Value>::new();
    for value in remote {
        if let Some(key) = record_key(value, primary_key, fallback_primary_key, secondary_key, fallback_secondary_key) {
            records.insert(key, value.clone());
        }
    }
    for value in local {
        let Some(key) = record_key(value, primary_key, fallback_primary_key, secondary_key, fallback_secondary_key) else {
            continue;
        };
        let replace = records.get(&key).is_none_or(|old| {
            timestamp_key.is_none_or(|timestamp| {
                number_field(value, timestamp)
                    .or_else(|| fallback_timestamp_key.and_then(|field| number_field(value, field)))
                    .unwrap_or(0)
                    >= number_field(old, timestamp)
                        .or_else(|| fallback_timestamp_key.and_then(|field| number_field(old, field)))
                        .unwrap_or(0)
            })
        });
        if replace {
            records.insert(key, value.clone());
        }
    }
    records.into_values().collect()
}

fn array_section(document: &VaultSnapshotDocument, name: &str) -> Vec<Value> {
    document
        .section(name)
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default()
}

fn array_field(value: &Value, name: &str) -> Vec<Value> {
    value
        .get(name)
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default()
}

fn number_field(value: &Value, name: &str) -> Option<i64> {
    value
        .get(name)
        .and_then(|value| value.as_i64().or_else(|| value.as_str()?.parse().ok()))
}

fn number_field_value(value: &Map<String, Value>, name: &str) -> Option<i64> {
    value
        .get(name)
        .and_then(|value| value.as_i64().or_else(|| value.as_str()?.parse().ok()))
}

fn string_field(value: &Value, name: &str) -> Option<String> {
    value
        .get(name)
        .and_then(|value| value.as_str().map(ToOwned::to_owned))
}

fn string_field_value(value: &Map<String, Value>, name: &str) -> Option<String> {
    value
        .get(name)
        .and_then(Value::as_str)
        .map(ToOwned::to_owned)
}

fn invalid_payload(message: &str) -> KonError {
    KonError::InvalidEncryptedData(message.into())
}

fn now_millis() -> Result<i64> {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis().min(i64::MAX as u128) as i64)
        .map_err(|error| KonError::InvalidConfiguration(error.to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::sync::crypto::SyncCrypto;
    use serde_json::json;

    fn base_document() -> VaultSnapshotDocument {
        let mut document = VaultSnapshotDocument::default();
        document.set_section("categories", json!([]));
        document.set_section("history", json!([]));
        document.set_section("favourites", json!([]));
        document.set_section("bookmarks", json!([]));
        document
    }

    fn remote_item(id: &str, updated_at: i64) -> SyncVaultItem {
        SyncVaultItem {
            id: id.into(),
            user_id: Some("phone-user".into()),
            encrypted_payload: String::new(),
            version: 1,
            deleted_at: None,
            created_at: updated_at,
            updated_at,
        }
    }

    fn manga() -> Value {
        json!({
            "id": 42,
            "title": "Example Manga",
            "url": "https://source.example.test/manga/42",
            "public_url": "https://source.example.test/manga/42",
            "cover_url": "https://source.example.test/cover.jpg",
            "source": "source.example.test",
            "rating": 8.5,
            "nsfw": false,
            "tags": []
        })
    }

    #[test]
    fn applies_all_phone_granular_payload_types() {
        let mut document = base_document();

        let category = json!({
            "type": "category",
            "category": {
                "category_id": 5,
                "created_at": 10,
                "updated_at": 10,
                "sort_key": 0,
                "title": "Phone favorites",
                "order": "NEWEST",
                "track": true,
                "show_in_lib": true,
                "sync_id": "phone-category"
            },
            "updated_at": 10,
            "deleted_at": 0
        });
        assert!(apply_remote_payload(
            &mut document,
            &remote_item("category:phone-category", 10),
            &category
        ).unwrap());

        let history = json!({
            "type": "history",
            "history": {
                "manga_id": 42,
                "created_at": 10,
                "updated_at": 20,
                "chapter_id": 3,
                "page": 7,
                "scroll": 0.25,
                "percent": 0.7,
                "chapters": 10,
                "manga": manga(),
                "phone_only_field": "keep this"
            },
            "deleted_at": 0
        });
        assert!(apply_remote_payload(
            &mut document,
            &remote_item("history:42", 20),
            &history
        ).unwrap());

        let favourite = json!({
            "type": "favourite",
            "favourite": {
                "manga_id": 42,
                "category_id": 5,
                "sort_key": 0,
                "pinned": true,
                "created_at": 21,
                "manga": manga(),
                "category_sync_id": "phone-category"
            },
            "category_sync_id": "phone-category",
            "deleted_at": 0
        });
        assert!(apply_remote_payload(
            &mut document,
            &remote_item("favourite:42:phone-category", 21),
            &favourite
        ).unwrap());

        let bookmark = json!({
            "type": "bookmark",
            "manga": manga(),
            "tags": [],
            "bookmark": {
                "manga_id": 42,
                "page_id": 9001,
                "chapter_id": 3,
                "page": 7,
                "scroll": 12,
                "image_url": "https://source.example.test/page.png",
                "created_at": 22,
                "percent": 0.7
            },
            "deleted_at": 0
        });
        assert!(apply_remote_payload(
            &mut document,
            &remote_item("bookmark:42:9001", 22),
            &bookmark
        ).unwrap());

        assert_eq!(document.section("categories").unwrap()[0]["title"], "Phone favorites");
        assert_eq!(document.section("history").unwrap()[0]["phone_only_field"], "keep this");
        assert_eq!(document.section("favourites").unwrap()[0]["category_sync_id"], "phone-category");
        assert_eq!(document.section("bookmarks").unwrap()[0]["bookmarks"][0]["page_id"], 9001);
        assert!(known_bookmark_ids(&document).contains("bookmark:42:9001"));

        let tombstone = json!({
            "type": "bookmark_tombstone",
            "manga_id": 42,
            "page_id": 9001,
            "deleted_at": 30
        });
        assert!(apply_remote_payload(
            &mut document,
            &remote_item("bookmark:42:9001", 30),
            &tombstone
        ).unwrap());
        assert!(known_bookmark_ids(&document).is_empty());
    }

    #[test]
    fn stale_history_and_favorites_cannot_overwrite_newer_local_state() {
        let mut document = base_document();
        document.set_section("categories", json!([{
            "category_id": 5, "sync_id": "cat-5", "title": "Favorites",
            "created_at": 5, "updated_at": 10
        }]));
        document.set_section("history", json!([{
            "manga_id": 42, "updated_at": 200, "page": 9
        }]));
        document.set_section("favourites", json!([{
            "manga_id": 42, "category_id": 5, "category_sync_id": "cat-5",
            "created_at": 20, "updated_at": 200, "pinned": true
        }]));

        let stale_history = json!({
            "type":"history",
            "history":{"manga_id":42,"updated_at":100,"page":1}
        });
        let stale_favourite = json!({
            "type":"favourite",
            "favourite":{"manga_id":42,"category_id":5,"category_sync_id":"cat-5","created_at":20,"updated_at":100,"pinned":false},
            "category_sync_id":"cat-5"
        });
        assert!(!apply_remote_payload(
            &mut document,
            &remote_item("history:42", 100),
            &stale_history
        ).unwrap());
        assert!(!apply_remote_payload(
            &mut document,
            &remote_item("favourite:42:cat-5", 100),
            &stale_favourite
        ).unwrap());

        assert_eq!(document.section("history").unwrap()[0]["page"], 9);
        assert_eq!(document.section("favourites").unwrap()[0]["pinned"], true);
    }

    #[test]
    fn full_snapshot_merge_preserves_unknown_phone_sections_and_newer_progress() {
        let mut remote = base_document();
        remote.set_section("history", json!([{"manga_id":42,"updated_at":100,"page":2}]));
        remote.set_section("settings", json!({"phone_theme":"dark","keep_setting":true}));

        let mut local = base_document();
        local.set_section("history", json!([{"manga_id":42,"updated_at":200,"page":8}]));
        local.set_section("settings", json!({"desktop_theme":"dark"}));
        local.set_section("statistics", json!({"chapters_read":42}));

        let merged = merge_snapshots(&remote, &local, 150);
        assert_eq!(merged.section("history").unwrap()[0]["page"], 8);
        assert_eq!(merged.section("settings").unwrap()["phone_theme"], "dark");
        assert_eq!(merged.section("statistics").unwrap()["chapters_read"], 42);
    }

    #[test]
    fn built_upserts_are_decryptable_by_the_futon_item_aad_contract() {
        let mut document = base_document();
        document.set_section("categories", json!([{
            "category_id": 5, "sync_id": "cat-5", "title": "Favorites",
            "created_at": 10, "updated_at": 10
        }]));
        document.set_section("history", json!([{
            "manga_id": 42, "created_at": 10, "updated_at": 20,
            "chapter_id": 3, "page": 4, "percent": 0.5, "manga": manga()
        }]));
        document.set_section("favourites", json!([{
            "manga_id": 42, "category_id": 5, "category_sync_id": "cat-5",
            "created_at": 10, "pinned": true, "manga": manga()
        }]));
        document.set_section("bookmarks", json!([{
            "manga": manga(),
            "tags": [],
            "bookmarks": [{
                "manga_id": 42, "page_id": 9001, "chapter_id": 3,
                "page": 4, "scroll": 0, "image_url":"https://source.test/p.png",
                "created_at":20, "percent":0.5
            }]
        }]));

        let key = [0x52; 32];
        let (upserts, current) = build_upserts(
            &document,
            "phone-user",
            &key,
            0,
            true,
            &[],
            &BTreeSet::new(),
            100,
        ).unwrap();
        assert_eq!(upserts.len(), 4);
        assert!(current.contains("bookmark:42:9001"));

        for item in upserts {
            let plaintext = SyncCrypto::decrypt_item(
                &key,
                "phone-user",
                &item.id,
                &item.encrypted_payload,
            ).unwrap();
            let payload: Value = serde_json::from_slice(&plaintext).unwrap();
            assert!(matches!(
                payload["type"].as_str(),
                Some("category" | "history" | "favourite" | "bookmark")
            ));
        }
    }

    #[test]
    fn bookmark_ids_are_strictly_parsed() {
        assert_eq!(parse_bookmark_id("bookmark:42:9001"), Some((42, 9001)));
        assert_eq!(parse_bookmark_id("bookmark:42:9001:extra"), None);
        assert_eq!(parse_bookmark_id("history:42"), None);
    }
}
