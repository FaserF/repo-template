"""Shared internal Scrum issue key, canonical labels, deep links, version lifecycle, and board core."""

from .client import ScrumHttpClient
from .deep_links import (
    build_agy_task_url,
    build_cevlon_board_url,
    build_cevlon_issue_url,
    build_sentinel_issue_url,
    build_task_jump_links,
    sanitize_base_url,
)
from .keys import (
    BLOCKED_PREFIXES,
    DEFAULT_REPO_PREFIXES,
    INTERNAL_KEY_RE,
    extract_internal_issue_refs,
    is_valid_internal_key,
    normalize_repo_slug,
    resolve_repo_prefix,
    strip_internal_issue_refs,
)
from .labels import (
    AREA_LABELS,
    CANONICAL_LABELS,
    FIXED_LABELS,
    LABEL_METADATA,
    PRIORITY_LABELS,
    STATUS_LABELS,
    TYPE_LABELS,
    infer_area_labels,
    is_canonical_label,
    normalize_labels,
    sanitize_labels,
    set_exclusive_label,
    severity_to_priority_label,
    status_to_label,
)
from .schema import (
    DEFAULT_SCRUM_SETTINGS,
    PRIORITY_ORDER,
    VALID_STATUSES,
    is_internal_only_task,
)
from .store import UnifiedScrumStore
from .version_map import (
    CHANNEL_LABELS,
    CHANNEL_RANK,
    apply_channel_label,
    classify_version_channel,
    compute_commit_transition,
    compute_release_promotion,
    severity_to_priority,
)

__version__ = "12.5.0"

__all__ = [
    "AREA_LABELS",
    "BLOCKED_PREFIXES",
    "CANONICAL_LABELS",
    "CHANNEL_LABELS",
    "CHANNEL_RANK",
    "DEFAULT_REPO_PREFIXES",
    "DEFAULT_SCRUM_SETTINGS",
    "FIXED_LABELS",
    "INTERNAL_KEY_RE",
    "LABEL_METADATA",
    "PRIORITY_LABELS",
    "PRIORITY_ORDER",
    "STATUS_LABELS",
    "TYPE_LABELS",
    "VALID_STATUSES",
    "ScrumHttpClient",
    "UnifiedScrumStore",
    "apply_channel_label",
    "build_agy_task_url",
    "build_cevlon_board_url",
    "build_cevlon_issue_url",
    "build_sentinel_issue_url",
    "build_task_jump_links",
    "classify_version_channel",
    "compute_commit_transition",
    "compute_release_promotion",
    "extract_internal_issue_refs",
    "infer_area_labels",
    "is_canonical_label",
    "is_internal_only_task",
    "is_valid_internal_key",
    "normalize_labels",
    "normalize_repo_slug",
    "resolve_repo_prefix",
    "sanitize_base_url",
    "sanitize_labels",
    "set_exclusive_label",
    "severity_to_priority",
    "severity_to_priority_label",
    "status_to_label",
    "strip_internal_issue_refs",
]
