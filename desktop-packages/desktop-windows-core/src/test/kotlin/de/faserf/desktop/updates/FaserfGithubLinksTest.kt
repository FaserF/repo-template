// SPDX-License-Identifier: MIT
package de.faserf.desktop.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfGithubLinksTest {
    @Test
    fun buildsCanonicalUrlsAndVerifiesTrustedOwnerRepoAssets() {
        assertEquals("https://github.com/FaserF/repo-template", FaserfGithubLinks.repoUrl("FaserF/repo-template"))
        assertEquals("https://github.com/FaserF/repo-template/releases.atom", FaserfGithubLinks.atomFeedUrl("FaserF/repo-template"))
        assertEquals(
            "https://api.github.com/repositories/42/releases/latest",
            FaserfGithubLinks.repoIdLatestReleaseApiUrl(42L),
        )
        assertTrue(
            FaserfGithubLinks.verifyTrustedAssetUrl(
                "https://github.com/FaserF/repo-template/releases/download/v1.0.0/setup.exe",
                "FaserF/repo-template",
            ),
        )
        assertFalse(
            FaserfGithubLinks.verifyTrustedAssetUrl(
                "https://github.com/SomeoneElse/repo-template/releases/download/v1.0.0/setup.exe",
                "FaserF/repo-template",
            ),
        )
    }
}
