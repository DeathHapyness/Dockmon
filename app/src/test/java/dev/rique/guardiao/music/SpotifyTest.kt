package dev.rique.guardiao.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class SpotifyTest {
    @Test
    fun challenge_known_vector() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun verifier_length_and_alphabet() {
        val v = Pkce.verifier(SecureRandom())
        assertEquals(64, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it in "-._~" })
    }

    @Test
    fun auth_url_contains_scopes_and_redirect() {
        val url = Pkce.authUrl("abc", "xyz", "guardiao://callback")
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"))
        assertTrue(url.contains("client_id=abc"))
        assertTrue(url.contains("code_challenge=xyz"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("redirect_uri=guardiao%3A%2F%2Fcallback"))
        assertTrue(url.contains("scope=user-read-currently-playing%20user-read-playback-state%20user-modify-playback-state%20user-read-recently-played"))
    }

    @Test
    fun parse_playing() {
        val body = """{"is_playing":true,"item":{"name":"Song","artists":[{"name":"A"},{"name":"B"}],
            "album":{"images":[{"url":"big","width":640},{"url":"mid","width":300},{"url":"small","width":64}]}}}"""
        assertEquals(PlayResult.Playing(NowPlaying("Song", "A, B", "mid", true)), SpotifyParser.nowPlaying(200, body))
    }

    @Test
    fun parse_204_is_nothing_playing() {
        assertEquals(PlayResult.Nothing, SpotifyParser.nowPlaying(204, null))
        assertEquals(PlayResult.Nothing, SpotifyParser.nowPlaying(200, """{"is_playing":false,"item":null}"""))
    }

    @Test
    fun parse_401_is_auth_error() {
        assertEquals(PlayResult.AuthError, SpotifyParser.nowPlaying(401, "{}"))
    }

    @Test
    fun control_404_maps_to_no_device() {
        assertNull(SpotifyParser.control(204))
        assertEquals(PlayResult.NoDevice, SpotifyParser.control(404))
        assertEquals(PlayResult.AuthError, SpotifyParser.control(401))
    }

    @Test
    fun volume_reads_device_percent() {
        assertEquals(40, SpotifyParser.volume(200, """{"device":{"volume_percent":40}}"""))
        assertNull(SpotifyParser.volume(200, """{"device":{"volume_percent":null}}"""))
        assertNull(SpotifyParser.volume(204, null))
    }

    private fun item(uri: String, name: String, type: String = "album") =
        """{"track":{"album":{"album_type":"$type","uri":"$uri","name":"$name","images":[{"url":"$uri-big","width":640},{"url":"$uri-mid","width":300}]}}}"""

    @Test
    fun recent_albums_dedupes_keeping_most_recent_first() {
        val body = """{"items":[${item("a1", "One")},${item("a2", "Two")},${item("a1", "One")}]}"""
        assertEquals(
            AlbumsResult.Ok(listOf(Album("a1", "One", "a1-mid"), Album("a2", "Two", "a2-mid"))),
            SpotifyParser.recentAlbums(200, body),
        )
    }

    @Test
    fun recent_albums_respects_limit_and_skips_items_without_album() {
        val body = """{"items":[{"track":null},${item("a1", "One")},${item("a2", "Two")},${item("a3", "Three")}]}"""
        val r = SpotifyParser.recentAlbums(200, body, limit = 2) as AlbumsResult.Ok
        assertEquals(listOf("a1", "a2"), r.albums.map { it.uri })
    }

    @Test
    fun recent_albums_errors() {
        assertEquals(AlbumsResult.Failed(PlayResult.AuthError), SpotifyParser.recentAlbums(403, "{}"))
        assertEquals(AlbumsResult.Failed(PlayResult.AuthError), SpotifyParser.recentAlbums(401, null))
        assertEquals(AlbumsResult.Failed(PlayResult.NetError), SpotifyParser.recentAlbums(500, null))
        assertEquals(AlbumsResult.Failed(PlayResult.NetError), SpotifyParser.recentAlbums(200, "not json"))
        assertEquals(AlbumsResult.Ok(emptyList()), SpotifyParser.recentAlbums(200, """{"items":[]}"""))
    }

    @Test
    fun recent_albums_skips_singles_and_compilations() {
        val body = """{"items":[${item("s1", "Single", "single")},${item("a1", "One")},${item("c1", "Hits", "compilation")}]}"""
        assertEquals(AlbumsResult.Ok(listOf(Album("a1", "One", "a1-mid"))), SpotifyParser.recentAlbums(200, body))
    }

    private fun track(id: String, name: String) =
        """{"id":"$id","name":"$name","artists":[{"name":"X"},{"name":"Y"}],"album":{"images":[{"url":"big","width":640},{"url":"tiny","width":64}]}}"""

    @Test
    fun album_tracks_are_listed_in_order() {
        val body = """{"items":[{"uri":"t1","name":"First","track_number":1},{"uri":"t2","name":"Second","track_number":2},{"name":"no uri"}]}"""
        assertEquals(listOf(AlbumTrack("t1", "First", 1), AlbumTrack("t2", "Second", 2)), SpotifyParser.albumTracks(200, body))
        assertEquals(emptyList<AlbumTrack>(), SpotifyParser.albumTracks(200, "{}"))
        assertNull(SpotifyParser.albumTracks(404, null))
        assertNull(SpotifyParser.albumTracks(200, "not json"))
    }

    @Test
    fun next_track_is_first_of_queue() {
        val body = """{"currently_playing":${track("c", "Now")},"queue":[${track("n1", "Next")},${track("n2", "After")}]}"""
        assertEquals(Neighbor("n1", "Next", "X, Y", "tiny"), SpotifyParser.nextTrack(200, body))
        assertNull(SpotifyParser.nextTrack(200, """{"queue":[]}"""))
        assertNull(SpotifyParser.nextTrack(401, null))
    }

    @Test
    fun previous_track_skips_the_current_one() {
        val body = """{"items":[{"track":${track("c", "Now")}},{"track":${track("p", "Prev")}}]}"""
        assertEquals("p", SpotifyParser.previousTrack(200, body, "c")?.id)
        assertEquals("c", SpotifyParser.previousTrack(200, body, "zzz")?.id)
        assertNull(SpotifyParser.previousTrack(200, """{"items":[{"track":${track("c", "Now")}}]}""", "c"))
        assertNull(SpotifyParser.previousTrack(500, null, "c"))
    }
}
