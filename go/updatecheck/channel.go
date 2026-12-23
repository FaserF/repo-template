package updatecheck

import (
	"path"
	"regexp"
	"sort"
	"strings"
)

// Channel represents a release subscription channel.
type Channel string

const (
	ChannelStable Channel = "stable"
	ChannelBeta   Channel = "beta"
	ChannelDev    Channel = "dev"
)

// ReleaseAsset is a normalized GitHub release asset.
type ReleaseAsset struct {
	Name               string `json:"name"`
	Size               int64  `json:"size"`
	Digest             string `json:"digest,omitempty"`
	BrowserDownloadURL string `json:"browser_download_url"`
}

// ReleaseInfo is a normalized GitHub release record.
type ReleaseInfo struct {
	TagName     string         `json:"tag_name"`
	Name        string         `json:"name"`
	Prerelease  bool           `json:"prerelease"`
	Draft       bool           `json:"draft"`
	PublishedAt string         `json:"published_at"`
	HTMLURL     string         `json:"html_url"`
	Body        string         `json:"body"`
	Assets      []ReleaseAsset `json:"assets"`
}

var (
	reDevTag  = regexp.MustCompile(`(?i)(^|[-.])dev([-.]|\d|$)`)
	reBetaTag = regexp.MustCompile(`(?i)-(alpha|a|beta|b|rc)([-.]?\d+)?`)
	reHex64   = regexp.MustCompile(`^[0-9a-fA-F]{64}$`)
)

// ClassifyRelease classifies a release into stable, beta, or dev.
func ClassifyRelease(r ReleaseInfo) Channel {
	norm := NormalizeVersion(r.TagName)
	if IsDevSHA(norm) || reDevTag.MatchString(norm) {
		return ChannelDev
	}
	if r.Prerelease || reBetaTag.MatchString(norm) {
		return ChannelBeta
	}
	return ChannelStable
}

// ChannelAllows reports whether a subscription channel accepts releaseChannel.
func ChannelAllows(channel, releaseChannel Channel) bool {
	switch channel {
	case ChannelDev:
		return true
	case ChannelBeta:
		return releaseChannel == ChannelStable || releaseChannel == ChannelBeta
	default:
		return releaseChannel == ChannelStable
	}
}

// SelectCandidate returns (target, between newest-first, skippedVersion).
func SelectCandidate(
	releases []ReleaseInfo,
	channel Channel,
	installedVersion string,
	requireAsset bool,
	skipVersion string,
) (*ReleaseInfo, []ReleaseInfo, string) {
	if channel == "" {
		channel = ChannelStable
	}
	var eligible []ReleaseInfo
	for _, rel := range releases {
		if rel.Draft || IsMutableTag(rel.TagName) {
			continue
		}
		if !ChannelAllows(channel, ClassifyRelease(rel)) {
			continue
		}
		if requireAsset && len(rel.Assets) == 0 {
			continue
		}
		if strings.TrimSpace(installedVersion) != "" {
			cmp, ok := CompareVersions(rel.TagName, installedVersion, rel.PublishedAt, "")
			if !ok || cmp <= 0 {
				continue
			}
		}
		eligible = append(eligible, rel)
	}
	sort.SliceStable(eligible, func(i, j int) bool {
		cmp, ok := CompareVersions(eligible[i].TagName, eligible[j].TagName, eligible[i].PublishedAt, eligible[j].PublishedAt)
		if ok && cmp != 0 {
			return cmp > 0
		}
		return eligible[i].PublishedAt > eligible[j].PublishedAt
	})
	if len(eligible) == 0 {
		return nil, nil, ""
	}
	target := eligible[0]
	if strings.TrimSpace(skipVersion) != "" {
		ns := strings.ToLower(NormalizeVersion(skipVersion))
		nt := strings.ToLower(NormalizeVersion(target.TagName))
		cmp, ok := CompareVersions(target.TagName, skipVersion, "", "")
		if (ns != "" && ns == nt) || (ok && cmp == 0) {
			return nil, nil, target.TagName
		}
	}
	return &target, eligible, ""
}

// ParseDigest extracts a lowercase 64-hex SHA-256 digest.
func ParseDigest(raw string) string {
	s := strings.TrimSpace(raw)
	if strings.HasPrefix(strings.ToLower(s), "sha256:") {
		s = strings.TrimSpace(s[7:])
	}
	if reHex64.MatchString(s) {
		return strings.ToLower(s)
	}
	return ""
}

// ParseSHA256Sums matches assetName by basename against SHA256SUMS.txt content.
func ParseSHA256Sums(rawText, assetName string) string {
	target := strings.ToLower(path.Base(strings.ReplaceAll(assetName, `\`, "/")))
	for _, line := range strings.Split(rawText, "\n") {
		s := strings.TrimSpace(line)
		if s == "" || strings.HasPrefix(s, "#") {
			continue
		}
		fields := strings.Fields(s)
		if len(fields) < 2 || !reHex64.MatchString(fields[0]) {
			continue
		}
		entry := strings.ToLower(path.Base(strings.ReplaceAll(strings.TrimLeft(fields[1], "*"), `\`, "/")))
		if entry == target {
			return strings.ToLower(fields[0])
		}
	}
	return ""
}
