// SPDX-License-Identifier: MIT
package de.faserf.common

/**
 * Runtime-configurable project identity defaults shared across Android modules.
 * Host applications override values at startup via [configure] so library artifacts
 * remain free of app-specific package identifiers or private metadata.
 */
object ProjectIdentityDefaults {
    @Volatile var DISPLAY_NAME: String = "Cevlon"
        private set

    @Volatile var SHORT_NAME: String = "Cevlon"
        private set

    @Volatile var SLUG: String = "cevlon"
        private set

    @Volatile var SERVICE_ID: String = "cevlon-hub"
        private set

    @Volatile var REPO_SLUG: String = "FaserF/cevlon"
        private set

    @Volatile var REPO_URL: String = "https://github.com/FaserF/cevlon"
        private set

    @Volatile var PAGES_URL: String = "https://faserf.github.io/cevlon/"
        private set

    @Volatile var PAGES_HOST: String = "faserf.github.io/cevlon"
        private set

    @Volatile var RELEASES_URL: String = "https://github.com/FaserF/cevlon/releases"
        private set

    @Volatile var CHANGELOG_URL: String = "https://github.com/FaserF/cevlon/blob/main/CHANGELOG.md"
        private set

    @Volatile var URI_SCHEME: String = "cevlon"
        private set

    @Volatile var PACKAGE_ID: String = "de.faserf.launcher"
        private set

    @Volatile var VERSION: String = "0.9.1-dev0"
        private set

    fun configure(
        displayName: String = DISPLAY_NAME,
        shortName: String = SHORT_NAME,
        slug: String = SLUG,
        serviceId: String = SERVICE_ID,
        repoSlug: String = REPO_SLUG,
        repoUrl: String = REPO_URL,
        pagesUrl: String = PAGES_URL,
        pagesHost: String = PAGES_HOST,
        releasesUrl: String = RELEASES_URL,
        changelogUrl: String = CHANGELOG_URL,
        uriScheme: String = URI_SCHEME,
        packageId: String = PACKAGE_ID,
        version: String = VERSION,
    ) {
        DISPLAY_NAME = displayName
        SHORT_NAME = shortName
        SLUG = slug
        SERVICE_ID = serviceId
        REPO_SLUG = repoSlug
        REPO_URL = repoUrl
        PAGES_URL = pagesUrl
        PAGES_HOST = pagesHost
        RELEASES_URL = releasesUrl
        CHANGELOG_URL = changelogUrl
        URI_SCHEME = uriScheme
        PACKAGE_ID = packageId
        VERSION = version
    }
}
