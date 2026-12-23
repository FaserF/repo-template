package updatecheck

import (
	"context"
	"encoding/json"
	"encoding/xml"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	DefaultTTL            = 24 * time.Hour
	DefaultManualCooldown = 15 * time.Minute
	DefaultTimeout        = 10 * time.Second
)

// RepoCacheEntry is persisted per owner/repo in schema v2 JSON cache.
type RepoCacheEntry struct {
	ETag          string        `json:"etag"`
	FetchedAt     int64         `json:"fetched_at"`
	NextAllowedAt int64         `json:"next_allowed_at"`
	BackoffStep   int           `json:"backoff_step"`
	Source        string        `json:"source"`
	LastError     string        `json:"last_error,omitempty"`
	Releases      []ReleaseInfo `json:"releases"`
}

// CheckResult is the unified check output.
type CheckResult struct {
	Status           string        `json:"status"` // available | up_to_date | failed
	InstalledVersion string        `json:"installed_version"`
	Source           string        `json:"source"` // api | atom | raw | cache
	Stale            bool          `json:"stale"`
	CheckedAt        int64         `json:"checked_at"`
	NextAllowedAt    int64         `json:"next_allowed_at"`
	Target           *ReleaseInfo  `json:"target,omitempty"`
	Between          []ReleaseInfo `json:"between,omitempty"`
	SkippedVersion   string        `json:"skipped_version,omitempty"`
	Reason           string        `json:"reason,omitempty"`
}

// CacheStore persists repo entries atomically to disk.
type CacheStore struct {
	path  string
	mu    sync.Mutex
	repos map[string]RepoCacheEntry
}

// NewCacheStore loads or initializes a JSON cache at path (empty = in-memory only).
func NewCacheStore(cachePath string) *CacheStore {
	s := &CacheStore{path: cachePath, repos: map[string]RepoCacheEntry{}}
	if cachePath != "" {
		if raw, err := os.ReadFile(cachePath); err == nil {
			var doc struct {
				Repos map[string]RepoCacheEntry `json:"repos"`
			}
			if json.Unmarshal(raw, &doc) == nil && doc.Repos != nil {
				s.repos = doc.Repos
			}
		}
	}
	return s
}

func (s *CacheStore) Get(repo string) RepoCacheEntry {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.repos[repo]
}

func (s *CacheStore) Set(repo string, entry RepoCacheEntry) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.repos[repo] = entry
	if s.path == "" {
		return
	}
	doc := struct {
		SchemaVersion int                       `json:"schema_version"`
		Repos         map[string]RepoCacheEntry `json:"repos"`
	}{SchemaVersion: 2, Repos: s.repos}
	data, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		return
	}
	_ = os.MkdirAll(filepath.Dir(s.path), 0o755)
	tmp := s.path + ".tmp"
	if os.WriteFile(tmp, data, 0o600) == nil {
		_ = os.Rename(tmp, s.path)
	}
}

// Checker executes single-flight GitHub release checks with ETag, backoff, and fallbacks.
type Checker struct {
	Client         *http.Client
	Cache          *CacheStore
	AppName        string
	AppVersion     string
	DefaultBranch  string
	TTL            time.Duration
	ManualCooldown time.Duration
	Now            func() time.Time
	mu             sync.Mutex
}

func NewChecker(cache *CacheStore, appName, appVersion string) *Checker {
	if cache == nil {
		cache = NewCacheStore("")
	}
	return &Checker{
		Client:         &http.Client{Timeout: DefaultTimeout},
		Cache:          cache,
		AppName:        appName,
		AppVersion:     appVersion,
		DefaultBranch:  "main",
		TTL:            DefaultTTL,
		ManualCooldown: DefaultManualCooldown,
		Now:            time.Now,
	}
}

func (c *Checker) doGet(ctx context.Context, url, etag string) (*http.Response, []byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, nil, err
	}
	req.Header.Set("Accept", "application/vnd.github+json")
	req.Header.Set("X-GitHub-Api-Version", "2022-11-28")
	req.Header.Set("User-Agent", fmt.Sprintf("faserf-update/8.4.0 (%s/%s)", c.AppName, c.AppVersion))
	if etag != "" {
		req.Header.Set("If-None-Match", etag)
	}
	resp, err := c.Client.Do(req)
	if err != nil {
		return nil, nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4*1024*1024))
	return resp, body, err
}

// Check queries GitHub Releases with caching, backoff, and Atom/CHANGELOG fallbacks.
func (c *Checker) Check(ctx context.Context, ownerRepo, installed string, channel Channel, force bool, skipVersion string) CheckResult {
	c.mu.Lock()
	defer c.mu.Unlock()

	now := c.Now().Unix()
	entry := c.Cache.Get(ownerRepo)
	age := int64(1 << 60)
	if entry.FetchedAt > 0 {
		age = now - entry.FetchedAt
	}
	ttl := int64(c.TTL.Seconds())
	cooldown := int64(c.ManualCooldown.Seconds())
	if entry.NextAllowedAt > now || (len(entry.Releases) > 0 && ((force && age < cooldown) || (!force && age < ttl))) {
		return buildResult(entry, installed, channel, skipVersion, age >= ttl, now)
	}

	apiURL := fmt.Sprintf("https://api.github.com/repos/%s/releases?per_page=30", ownerRepo)
	resp, body, err := c.doGet(ctx, apiURL, entry.ETag)
	if err == nil && resp.StatusCode == http.StatusNotModified && len(entry.Releases) > 0 {
		entry.FetchedAt = now
		entry.NextAllowedAt = 0
		entry.BackoffStep = 0
		entry.Source = "api"
		entry.LastError = ""
		c.Cache.Set(ownerRepo, entry)
		return buildResult(entry, installed, channel, skipVersion, false, now)
	}
	if err == nil && resp.StatusCode == http.StatusOK {
		var releases []ReleaseInfo
		if json.Unmarshal(body, &releases) == nil {
			etag := resp.Header.Get("ETag")
			if etag == "" {
				etag = entry.ETag
			}
			entry = RepoCacheEntry{ETag: etag, FetchedAt: now, Source: "api", Releases: releases}
			c.Cache.Set(ownerRepo, entry)
			return buildResult(entry, installed, channel, skipVersion, false, now)
		}
	}

	reason := "network_error"
	if err == nil {
		if resp.StatusCode == http.StatusTooManyRequests || (resp.StatusCode == http.StatusForbidden && (resp.Header.Get("X-RateLimit-Remaining") == "" || resp.Header.Get("X-RateLimit-Remaining") == "0")) {
			reason = fmt.Sprintf("rate_limited_%d", resp.StatusCode)
			wait := computeRateLimitWait(resp.Header, now)
			entry.NextAllowedAt = now + wait
		} else {
			reason = fmt.Sprintf("http_%d", resp.StatusCode)
			entry.BackoffStep++
			entry.NextAllowedAt = now + computeBackoff(entry.BackoffStep)
		}
	} else {
		entry.BackoffStep++
		entry.NextAllowedAt = now + computeBackoff(entry.BackoffStep)
	}
	entry.LastError = reason

	if fb, src := c.tryFallbacks(ctx, ownerRepo); len(fb) > 0 {
		entry.Releases = fb
		entry.Source = src
		entry.FetchedAt = now
		c.Cache.Set(ownerRepo, entry)
		return buildResult(entry, installed, channel, skipVersion, false, now)
	}

	c.Cache.Set(ownerRepo, entry)
	if len(entry.Releases) > 0 {
		staleEntry := entry
		staleEntry.Source = "cache"
		return buildResult(staleEntry, installed, channel, skipVersion, true, now)
	}
	return CheckResult{Status: "failed", InstalledVersion: installed, Source: "cache", Stale: true, CheckedAt: now, NextAllowedAt: entry.NextAllowedAt, Reason: reason}
}

func computeRateLimitWait(h http.Header, now int64) int64 {
	if ra, err := strconv.ParseInt(strings.TrimSpace(h.Get("Retry-After")), 10, 64); err == nil {
		return clamp(ra, 60, 86400)
	}
	if rst, err := strconv.ParseInt(strings.TrimSpace(h.Get("X-RateLimit-Reset")), 10, 64); err == nil {
		return clamp(rst-now, 60, 86400)
	}
	return 3600
}

func computeBackoff(step int) int64 {
	if step < 1 {
		step = 1
	}
	wait := int64(300) << (step - 1)
	if wait > 21600 || wait < 0 {
		return 21600
	}
	return wait
}

func clamp(v, minV, maxV int64) int64 {
	if v < minV {
		return minV
	}
	if v > maxV {
		return maxV
	}
	return v
}

func buildResult(entry RepoCacheEntry, installed string, channel Channel, skipVersion string, stale bool, now int64) CheckResult {
	target, between, skipped := SelectCandidate(entry.Releases, channel, installed, false, skipVersion)
	checked := entry.FetchedAt
	if checked == 0 {
		checked = now
	}
	if target == nil {
		return CheckResult{Status: "up_to_date", InstalledVersion: installed, Source: entry.Source, Stale: stale, CheckedAt: checked, NextAllowedAt: entry.NextAllowedAt, SkippedVersion: skipped}
	}
	return CheckResult{Status: "available", InstalledVersion: installed, Source: entry.Source, Stale: stale, CheckedAt: checked, NextAllowedAt: entry.NextAllowedAt, Target: target, Between: between}
}

func (c *Checker) tryFallbacks(ctx context.Context, ownerRepo string) ([]ReleaseInfo, string) {
	atomURL := fmt.Sprintf("https://github.com/%s/releases.atom", ownerRepo)
	if resp, body, err := c.doGet(ctx, atomURL, ""); err == nil && resp.StatusCode == http.StatusOK {
		if rels := ParseAtomReleases(body); len(rels) > 0 {
			return rels, "atom"
		}
	}
	branch := c.DefaultBranch
	if branch == "" {
		branch = "main"
	}
	rawURL := fmt.Sprintf("https://raw.githubusercontent.com/%s/%s/CHANGELOG.md", ownerRepo, branch)
	if resp, body, err := c.doGet(ctx, rawURL, ""); err == nil && resp.StatusCode == http.StatusOK {
		if rels := ParseChangelogReleases(string(body), ownerRepo); len(rels) > 0 {
			return rels, "raw"
		}
	}
	return nil, ""
}

// ParseAtomReleases parses GitHub releases.atom XML.
func ParseAtomReleases(xmlBytes []byte) []ReleaseInfo {
	var feed struct {
		Entries []struct {
			Title   string `xml:"title"`
			Updated string `xml:"updated"`
			Link    struct {
				Href string `xml:"href,attr"`
			} `xml:"link"`
			Content string `xml:"content"`
		} `xml:"entry"`
	}
	if xml.Unmarshal(xmlBytes, &feed) != nil {
		return nil
	}
	reTag := regexp.MustCompile(`/releases/tag/([^/?#]+)`)
	rePre := regexp.MustCompile(`(?i)-(alpha|a|beta|b|rc|dev)([-.]?\d+)?`)
	var out []ReleaseInfo
	for _, e := range feed.Entries {
		m := reTag.FindStringSubmatch(e.Link.Href)
		if m == nil {
			continue
		}
		tag := m[1]
		out = append(out, ReleaseInfo{TagName: tag, Name: e.Title, Prerelease: rePre.MatchString(tag), PublishedAt: e.Updated, HTMLURL: e.Link.Href, Body: e.Content})
	}
	return out
}

// ParseChangelogReleases extracts ## [x.y.z] sections from raw CHANGELOG.md.
func ParseChangelogReleases(md, ownerRepo string) []ReleaseInfo {
	reH := regexp.MustCompile(`(?m)^##\s+\[?v?([0-9][0-9A-Za-z._-]*)\]?(?:\s*[-–—]\s*(\d{4}-\d{2}-\d{2}))?.*$`)
	rePre := regexp.MustCompile(`(?i)-(alpha|a|beta|b|rc|dev)([-.]?\d+)?`)
	locs := reH.FindAllStringSubmatchIndex(md, -1)
	var out []ReleaseInfo
	for i, loc := range locs {
		ver := NormalizeVersion(md[loc[2]:loc[3]])
		if ver == "" {
			continue
		}
		date := ""
		if loc[4] >= 0 && loc[5] >= 0 {
			date = md[loc[4]:loc[5]] + "T00:00:00Z"
		}
		end := len(md)
		if i+1 < len(locs) {
			end = locs[i+1][0]
		}
		tag := "v" + ver
		out = append(out, ReleaseInfo{TagName: tag, Name: tag, Prerelease: rePre.MatchString(ver), PublishedAt: date, HTMLURL: fmt.Sprintf("https://github.com/%s/releases/tag/%s", ownerRepo, tag), Body: strings.TrimSpace(md[loc[1]:end])})
	}
	return out
}
