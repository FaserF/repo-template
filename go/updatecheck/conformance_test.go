package updatecheck

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func loadFixture(t *testing.T, name string) []byte {
	t.Helper()
	p := filepath.Join("..", "..", "shared", "ecosystem", "update-conformance", name)
	b, err := os.ReadFile(p)
	if err != nil {
		t.Fatalf("read fixture %s: %v", name, err)
	}
	return bytes.TrimPrefix(b, []byte("\xef\xbb\xbf"))
}

func TestVersionConformance(t *testing.T) {
	var data struct {
		MutableTags    []string `json:"mutable_tags"`
		NormalizeCases []struct {
			Input    string `json:"input"`
			Expected string `json:"expected"`
		} `json:"normalize_cases"`
		CompareCases []struct {
			A          string `json:"a"`
			B          string `json:"b"`
			APublished string `json:"a_published"`
			BPublished string `json:"b_published"`
			Expected   *int   `json:"expected"`
		} `json:"compare_cases"`
	}
	if err := json.Unmarshal(loadFixture(t, "version_compare.json"), &data); err != nil {
		t.Fatal(err)
	}
	for _, tag := range data.MutableTags {
		if !IsMutableTag(tag) {
			t.Errorf("expected mutable tag %q", tag)
		}
	}
	for _, c := range data.NormalizeCases {
		if got := NormalizeVersion(c.Input); got != c.Expected {
			t.Errorf("NormalizeVersion(%q) = %q, want %q", c.Input, got, c.Expected)
		}
	}
	for _, c := range data.CompareCases {
		got, ok := CompareVersions(c.A, c.B, c.APublished, c.BPublished)
		if c.Expected == nil {
			if ok {
				t.Errorf("CompareVersions(%q, %q) = %d, want incomparable", c.A, c.B, got)
			}
		} else if !ok || got != *c.Expected {
			t.Errorf("CompareVersions(%q, %q) = (%d, %v), want %d", c.A, c.B, got, ok, *c.Expected)
		}
	}
}

func TestChannelAndSumsConformance(t *testing.T) {
	var ch struct {
		Releases []ReleaseInfo `json:"releases"`
		Cases    []struct {
			Name            string  `json:"name"`
			Channel         Channel `json:"channel"`
			Installed       string  `json:"installed"`
			RequireAsset    bool    `json:"require_asset"`
			SkipVersion     string  `json:"skip_version"`
			ExpectedTag     *string `json:"expected_tag"`
			ExpectedSkipped string  `json:"expected_skipped"`
		} `json:"cases"`
	}
	if err := json.Unmarshal(loadFixture(t, "channel_select.json"), &ch); err != nil {
		t.Fatal(err)
	}
	for _, c := range ch.Cases {
		target, _, skipped := SelectCandidate(ch.Releases, c.Channel, c.Installed, c.RequireAsset, c.SkipVersion)
		gotTag := ""
		if target != nil {
			gotTag = target.TagName
		}
		wantTag := ""
		if c.ExpectedTag != nil {
			wantTag = *c.ExpectedTag
		}
		if gotTag != wantTag {
			t.Errorf("%s: got %q, want %q", c.Name, gotTag, wantTag)
		}
		if c.ExpectedSkipped != "" && skipped != c.ExpectedSkipped {
			t.Errorf("%s: skipped %q, want %q", c.Name, skipped, c.ExpectedSkipped)
		}
	}
}

func TestParseDigestAndSHA256Sums(t *testing.T) {
	validHex := "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
	if got := ParseDigest("SHA256: " + validHex); got != validHex {
		t.Errorf("ParseDigest with prefix = %q, want %q", got, validHex)
	}
	if got := ParseDigest("invalid"); got != "" {
		t.Errorf("ParseDigest invalid = %q, want empty", got)
	}
	sums := "# comment\n" + validHex + " *release/app-linux-amd64.tar.gz\nbadline\n"
	if got := ParseSHA256Sums(sums, "app-linux-amd64.tar.gz"); got != validHex {
		t.Errorf("ParseSHA256Sums match = %q, want %q", got, validHex)
	}
	if got := ParseSHA256Sums(sums, "missing.tar.gz"); got != "" {
		t.Errorf("ParseSHA256Sums missing = %q, want empty", got)
	}
}

func TestCacheStoreAndNewChecker(t *testing.T) {
	cachePath := filepath.Join(t.TempDir(), "cache.json")
	store := NewCacheStore(cachePath)
	entry := RepoCacheEntry{
		ETag:     `"abc"`,
		Source:   "api",
		Releases: []ReleaseInfo{{TagName: "v1.2.3"}},
	}
	store.Set("owner/repo", entry)
	reloaded := NewCacheStore(cachePath)
	got := reloaded.Get("owner/repo")
	if got.ETag != `"abc"` || len(got.Releases) != 1 || got.Releases[0].TagName != "v1.2.3" {
		t.Errorf("reloaded cache mismatch: %+v", got)
	}
	checker := NewChecker(reloaded, "test-app", "1.0.0")
	if checker.AppName != "test-app" || checker.AppVersion != "1.0.0" {
		t.Errorf("unexpected checker config: %+v", checker)
	}
}
