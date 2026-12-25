// SPDX-License-Identifier: MIT
package de.faserf.videobridge.enhancements

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockWriteClientTest {

    private val validUserId = "a1b2c3d4e5f60718293a4b5c6d7e8f90"

    @Test
    fun votesOnSegmentsAndCategoryCorrectionsWithExpectedEndpoints() {
        val captured = mutableListOf<SponsorBlockHttpRequest>()
        val client = SponsorBlockWriteClient(
            baseUrl = "https://sponsor.ajay.app/",
            transport = SponsorBlockHttpTransport { req ->
                captured += req
                SponsorBlockHttpResponse(200, "OK")
            },
        )

        val upvote = client.voteOnSegment(
            segmentUuid = "9876543210abcdef",
            localUserId = validUserId,
            voteType = SponsorBlockVoteType.UPVOTE,
        )
        assertTrue(upvote is SponsorBlockWriteResult.Success)
        assertEquals("POST", captured[0].method)
        assertTrue(captured[0].url.startsWith("https://sponsor.ajay.app/api/voteOnSponsorTime?"))
        assertTrue(captured[0].url.contains("UUID=9876543210abcdef"))
        assertTrue(captured[0].url.contains("type=1"))

        val catVote = client.voteCategoryOnSegment(
            segmentUuid = "9876543210abcdef",
            localUserId = validUserId,
            newCategory = SponsorBlockCategory.SELF_PROMO,
        )
        assertTrue(catVote is SponsorBlockWriteResult.Success)
        assertTrue(captured[1].url.contains("category=selfpromo"))
    }

    @Test
    fun submitsValidatedSegmentsToSkipSegmentsEndpoint() {
        var captured: SponsorBlockHttpRequest? = null
        val client = SponsorBlockWriteClient(
            transport = SponsorBlockHttpTransport { req ->
                captured = req
                SponsorBlockHttpResponse(200, """[{"UUID":"new-uuid-1"}]""")
            },
        )

        val result = client.submitSegments(
            videoId = "dQw4w9WgXcQ",
            localUserId = validUserId,
            videoDurationSec = 213.0,
            segments = listOf(
                SponsorBlockSegmentSubmission(
                    startTimeSec = 15.25,
                    endTimeSec = 42.5,
                    category = SponsorBlockCategory.SPONSOR,
                    actionType = SponsorBlockActionType.SKIP,
                ),
                SponsorBlockSegmentSubmission(
                    startTimeSec = 88.0,
                    endTimeSec = 88.0,
                    category = SponsorBlockCategory.POI_HIGHLIGHT,
                    actionType = SponsorBlockActionType.POI,
                ),
            ),
        )

        assertTrue(result is SponsorBlockWriteResult.Success)
        assertEquals("https://sponsor.ajay.app/api/skipSegments", captured?.url)
        val body = captured?.body.orEmpty()
        assertTrue(body.contains(""""videoID":"dQw4w9WgXcQ""""))
        assertTrue(body.contains(""""segment":[15.250,42.500]"""))
        assertTrue(body.contains(""""category":"sponsor""""))
        assertTrue(body.contains(""""category":"poi_highlight","actionType":"poi""""))
        assertTrue(body.contains(""""videoDuration":213.000"""))
    }

    @Test
    fun rejectsInvalidCategoriesBoundsAndHandlesHttpErrors() {
        val client = SponsorBlockWriteClient(
            transport = SponsorBlockHttpTransport { SponsorBlockHttpResponse(409, "Duplicate segment") },
        )

        // Mismatched category/actionType
        val mismatch = client.submitSegments(
            videoId = "dQw4w9WgXcQ",
            localUserId = validUserId,
            segments = listOf(
                SponsorBlockSegmentSubmission(
                    startTimeSec = 10.0,
                    endTimeSec = 20.0,
                    category = SponsorBlockCategory.POI_HIGHLIGHT,
                    actionType = SponsorBlockActionType.SKIP,
                ),
            ),
        )
        assertTrue(mismatch is SponsorBlockWriteResult.ValidationError)

        // Chapter without description
        val missingChapterDesc = client.submitSegments(
            videoId = "dQw4w9WgXcQ",
            localUserId = validUserId,
            segments = listOf(
                SponsorBlockSegmentSubmission(
                    startTimeSec = 0.0,
                    endTimeSec = 30.0,
                    category = SponsorBlockCategory.CHAPTER,
                    actionType = SponsorBlockActionType.CHAPTER,
                    description = "   ",
                ),
            ),
        )
        assertTrue(missingChapterDesc is SponsorBlockWriteResult.ValidationError)

        // Duplicate 409 response
        val duplicate = client.submitSegments(
            videoId = "dQw4w9WgXcQ",
            localUserId = validUserId,
            segments = listOf(
                SponsorBlockSegmentSubmission(10.0, 20.0, SponsorBlockCategory.INTRO),
            ),
        )
        assertTrue(duplicate is SponsorBlockWriteResult.Rejected)
        assertEquals(409, (duplicate as SponsorBlockWriteResult.Rejected).statusCode)

        // Network IOException
        val offlineClient = SponsorBlockWriteClient(
            transport = SponsorBlockHttpTransport { throw IOException("DNS unreachable") },
        )
        val offline = offlineClient.voteOnSegment("9876543210abcdef", validUserId, SponsorBlockVoteType.DOWNVOTE)
        assertTrue(offline is SponsorBlockWriteResult.NetworkError)
    }

    @Test
    fun hashesUserIdsAndVideoPrefixesDeterministically() {
        val singleHash = SponsorBlockWriteClient.hashUserId("test", iterations = 1)
        assertEquals("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", singleHash)

        val iteratedHash1 = SponsorBlockWriteClient.hashUserId(validUserId, iterations = 10)
        val iteratedHash2 = SponsorBlockWriteClient.hashUserId(validUserId, iterations = 10)
        assertEquals(64, iteratedHash1.length)
        assertEquals(iteratedHash1, iteratedHash2)

        val prefix = SponsorBlockWriteClient.hashVideoIdPrefix("dQw4w9WgXcQ", prefixLength = 4)
        assertEquals(4, prefix.length)

        val generated1 = SponsorBlockWriteClient.generateLocalUserId()
        val generated2 = SponsorBlockWriteClient.generateLocalUserId()
        assertEquals(36, generated1.length)
        assertNotEquals(generated1, generated2)
    }
}
