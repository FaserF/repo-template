// Package updatecheck implements the FaserF unified GitHub Releases update specification
// (no client tokens, ETag/304, persisted cache, rate-limit backoff, Atom/CHANGELOG fallbacks).
package updatecheck

import (
	"regexp"
	"strconv"
	"strings"
	"time"
)

var mutableTags = map[string]bool{
	"latest":           true,
	"main":             true,
	"master":           true,
	"edge":             true,
	"nightly":          true,
	"snapshot":         true,
	"canary":           true,
	"dev":              true,
	"up to date":       true,
	"update available": true,
	"unknown":          true,
}

var (
	reMutableSuffix = regexp.MustCompile(`(?i)[-_](?:latest|nightly|edge|canary|snapshot)$`)
	reBracketMeta   = regexp.MustCompile(`\s*[(\[].*?[)\]]`)
	reVariant       = regexp.MustCompile(`(?i)-(alpine|slim|bookworm|bullseye|jammy|noble)$`)
	rePrefixVerGo   = regexp.MustCompile(`^([a-zA-Z][a-zA-Z0-9._-]*?)-v?(\d+\..*)`)
	reDevSHA        = regexp.MustCompile(`(?i)^dev-[0-9a-f]{4,}$`)
	reCoreSplit     = regexp.MustCompile(`^(\d+(?:\.\d+)*)(.*)$`)
	reToken         = regexp.MustCompile(`[0-9]+|[a-zA-Z]+`)
	reSplitDelim    = regexp.MustCompile(`[._-]+`)
	stageAliases    = map[string]string{"a": "alpha", "b": "beta"}
	stageRank       = map[string]int{"dev": 0, "alpha": 1, "beta": 2, "rc": 3, "post": 5}
)

// IsMutableTag reports whether tag is a moving branch/channel alias or status placeholder.
func IsMutableTag(tag string) bool {
	t := strings.ToLower(strings.TrimSpace(tag))
	if t == "" {
		return false
	}
	if mutableTags[t] {
		return true
	}
	return reMutableSuffix.MatchString(t)
}

// IsDevSHA reports whether version is a dev-<sha> tag ordered by published_at.
func IsDevSHA(version string) bool {
	return reDevSHA.MatchString(NormalizeVersion(version))
}

// NormalizeVersion strips metadata, prefixes, leading 'v', and variant suffixes.
func NormalizeVersion(version string) string {
	cleaned := strings.TrimSpace(reBracketMeta.ReplaceAllString(version, ""))
	if cleaned == "" {
		return ""
	}
	if i := strings.IndexByte(cleaned, '+'); i >= 0 {
		cleaned = strings.TrimSpace(cleaned[:i])
	}
	if !reDevSHA.MatchString(cleaned) {
		if m := rePrefixVerGo.FindStringSubmatch(cleaned); m != nil {
			cleaned = m[2]
		}
	}
	if len(cleaned) >= 2 && (cleaned[0] == 'v' || cleaned[0] == 'V') && cleaned[1] >= '0' && cleaned[1] <= '9' {
		cleaned = cleaned[1:]
	}
	return strings.TrimSpace(reVariant.ReplaceAllString(cleaned, ""))
}

type preToken struct {
	isNum bool
	num   int64
	str   string
}

func tokenizePre(pre string) []preToken {
	trimmed := strings.Trim(pre, "._-")
	if trimmed == "" {
		return nil
	}
	var out []preToken
	for _, part := range reSplitDelim.Split(trimmed, -1) {
		if part == "" {
			continue
		}
		for _, tok := range reToken.FindAllString(part, -1) {
			if n, err := strconv.ParseInt(tok, 10, 64); err == nil {
				out = append(out, preToken{isNum: true, num: n})
			} else {
				low := strings.ToLower(tok)
				if alias, ok := stageAliases[low]; ok {
					low = alias
				}
				out = append(out, preToken{str: low})
			}
		}
	}
	return out
}

func parseParts(version string) ([]int64, []preToken, bool) {
	norm := NormalizeVersion(version)
	if norm == "" || IsMutableTag(norm) || reDevSHA.MatchString(norm) {
		return nil, nil, false
	}
	m := reCoreSplit.FindStringSubmatch(norm)
	if m == nil {
		return nil, nil, false
	}
	segs := strings.Split(m[1], ".")
	core := make([]int64, 0, len(segs))
	for _, s := range segs {
		n, err := strconv.ParseInt(s, 10, 64)
		if err != nil {
			return nil, nil, false
		}
		core = append(core, n)
	}
	preRaw := strings.TrimSpace(m[2])
	if preRaw == "" || strings.HasPrefix(preRaw, "+") {
		return core, nil, true
	}
	return core, tokenizePre(preRaw), true
}

func compareCore(a, b []int64) int {
	maxLen := len(a)
	if len(b) > maxLen {
		maxLen = len(b)
	}
	for i := 0; i < maxLen; i++ {
		var av, bv int64
		if i < len(a) {
			av = a[i]
		}
		if i < len(b) {
			bv = b[i]
		}
		if av < bv {
			return -1
		}
		if av > bv {
			return 1
		}
	}
	return 0
}

func comparePre(a, b []preToken) int {
	if len(a) == 0 && len(b) == 0 {
		return 0
	}
	if len(a) == 0 {
		if !b[0].isNum && b[0].str == "post" {
			return -1
		}
		return 1
	}
	if len(b) == 0 {
		if !a[0].isNum && a[0].str == "post" {
			return 1
		}
		return -1
	}
	if !a[0].isNum && !b[0].isNum {
		ra, oka := stageRank[a[0].str]
		rb, okb := stageRank[b[0].str]
		if oka && okb && ra != rb {
			if ra < rb {
				return -1
			}
			return 1
		}
	}
	minLen := len(a)
	if len(b) < minLen {
		minLen = len(b)
	}
	for i := 0; i < minLen; i++ {
		ia, ib := a[i], b[i]
		if ia == ib {
			continue
		}
		if ia.isNum && ib.isNum {
			if ia.num < ib.num {
				return -1
			}
			return 1
		}
		if ia.isNum && !ib.isNum {
			return -1
		}
		if !ia.isNum && ib.isNum {
			return 1
		}
		ra, oka := stageRank[ia.str]
		rb, okb := stageRank[ib.str]
		if oka && okb && ra != rb {
			if ra < rb {
				return -1
			}
			return 1
		}
		if ia.str < ib.str {
			return -1
		}
		return 1
	}
	if len(a) < len(b) {
		return -1
	}
	if len(a) > len(b) {
		return 1
	}
	return 0
}

// CompareVersions returns (-1/0/1, true) or (0, false) when incomparable.
func CompareVersions(a, b, aPublished, bPublished string) (int, bool) {
	if strings.TrimSpace(a) == "" || strings.TrimSpace(b) == "" {
		return 0, false
	}
	if IsMutableTag(a) || IsMutableTag(b) {
		return 0, false
	}
	if IsDevSHA(a) || IsDevSHA(b) {
		ta, erra := time.Parse(time.RFC3339, strings.TrimSpace(aPublished))
		tb, errb := time.Parse(time.RFC3339, strings.TrimSpace(bPublished))
		if erra != nil || errb != nil {
			return 0, false
		}
		if ta.Before(tb) {
			return -1, true
		}
		if ta.After(tb) {
			return 1, true
		}
		return 0, true
	}
	ca, pa, oka := parseParts(a)
	cb, pb, okb := parseParts(b)
	if !oka || !okb {
		return 0, false
	}
	if c := compareCore(ca, cb); c != 0 {
		return c, true
	}
	return comparePre(pa, pb), true
}

// IsNewer returns true strictly when candidate has higher precedence than installed.
func IsNewer(candidate, installed, candidatePublished, installedPublished string) bool {
	cmp, ok := CompareVersions(candidate, installed, candidatePublished, installedPublished)
	return ok && cmp == 1
}
