package de.faserf.updater

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConformanceTest {
    private fun loadJson(name: String): JSONObject {
        val text = javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader(Charsets.UTF_8).readText().removePrefix("\uFEFF")
        return JSONObject(text)
    }

    @Test
    fun versionCompareConformance() {
        val data = loadJson("version_compare.json")
        val mutable = data.getJSONArray("mutable_tags")
        for (i in 0 until mutable.length()) {
            assertTrue(VersionPrecedence.isMutableTag(mutable.getString(i)))
        }
        val norms = data.getJSONArray("normalize_cases")
        for (i in 0 until norms.length()) {
            val c = norms.getJSONObject(i)
            assertEquals(c.getString("input"), c.getString("expected"), VersionPrecedence.normalize(c.getString("input")))
        }
        val comps = data.getJSONArray("compare_cases")
        for (i in 0 until comps.length()) {
            val c = comps.getJSONObject(i)
            val expected: Int? = if (c.isNull("expected")) null else c.getInt("expected")
            val got = VersionPrecedence.compare(
                c.getString("a"),
                c.getString("b"),
                c.optString("a_published").ifEmpty { null },
                c.optString("b_published").ifEmpty { null },
            )
            assertEquals("${c.getString("a")} vs ${c.getString("b")}", expected, got)
        }
    }

    @Test
    fun channelAndAssetConformance() {
        val ch = loadJson("channel_select.json")
        val releases = UpdateRepository.parseReleasesJson(ch.getJSONArray("releases").toString())
        val cases = ch.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val sel = ChannelSelector.selectCandidate(
                releases,
                UpdateChannel.fromWire(c.getString("channel")),
                c.getString("installed"),
                null,
                c.getBoolean("require_asset"),
                if (c.isNull("skip_version")) null else c.getString("skip_version"),
            )
            val expectedTag: String? = if (c.isNull("expected_tag")) null else c.getString("expected_tag")
            assertEquals(c.getString("name"), expectedTag, sel.target?.tagName)
        }

        val assetData = loadJson("asset_select.json")
        val fakeRelease = UpdateRepository.parseReleasesJson("""[{"tag_name":"v1.2.0","assets":${assetData.getJSONArray("assets")}}]""").first()
        val sums = assetData.getString("sha256sums_sample")
        val aCases = assetData.getJSONArray("cases")
        for (i in 0 until aCases.length()) {
            val c = aCases.getJSONObject(i)
            val pats = buildList {
                val p = c.optJSONArray("patterns")
                if (p != null) for (j in 0 until p.length()) add(p.getString(j))
            }.ifEmpty { listOf("*") }
            val got = AssetSelector.selectAsset(
                fakeRelease,
                exactName = c.optString("exact_name").ifEmpty { null },
                patterns = pats,
                abi = c.optString("abi").ifEmpty { null },
                flavor = c.optString("flavor").ifEmpty { null },
                os = c.optString("os").ifEmpty { null },
                arch = c.optString("arch").ifEmpty { null },
                sha256SumsText = sums,
            )
            val expAsset: String? = if (c.isNull("expected_asset")) null else c.getString("expected_asset")
            val expSha: String? = if (c.isNull("expected_sha256")) null else c.getString("expected_sha256")
            assertEquals(c.getString("name"), expAsset, got.asset?.name)
            assertEquals(c.getString("name"), expSha, got.sha256)
        }
    }
}
