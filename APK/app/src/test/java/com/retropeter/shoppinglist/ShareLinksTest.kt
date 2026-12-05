package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareLinksTest {

    // 26 symbols of the Crockford alphabet.
    private val code = "7kq2m9xdabcdefgh0123456789"
    private val grouped = "7kq2-m9xd-abcd-efgh-0123-4567-89"

    @Test
    fun normalizeAcceptsCanonicalCode() {
        assertEquals(code, ShareLinks.normalizeCode(code))
    }

    @Test
    fun normalizeStripsDashesWhitespaceAndCase() {
        assertEquals(code, ShareLinks.normalizeCode(grouped))
        assertEquals(code, ShareLinks.normalizeCode("  7KQ2 M9XD-ABCD\tEFGH-0123 4567-89\n"))
    }

    @Test
    fun normalizeMapsLookalikes() {
        // o -> 0, i/l -> 1
        assertEquals(
            "0123456789abcdefgh01111111",
            ShareLinks.normalizeCode("O123456789ABCDEFGHoiIlL111"),
        )
    }

    @Test
    fun normalizeRejectsWrongLengthAndAlphabet() {
        assertNull(ShareLinks.normalizeCode(""))
        assertNull(ShareLinks.normalizeCode(code.dropLast(1)))
        assertNull(ShareLinks.normalizeCode(code + "0"))
        // u is not in the Crockford alphabet
        assertNull(ShareLinks.normalizeCode("u" + code.drop(1)))
        assertNull(ShareLinks.normalizeCode(code.dropLast(1) + "_"))
    }

    @Test
    fun formatGroupsByFour() {
        assertEquals(grouped, ShareLinks.formatCode(code))
    }

    @Test
    fun buildLinkPutsGroupedCodeInFragment() {
        assertEquals(
            "https://list.example.org/#$grouped",
            ShareLinks.buildLink("https://list.example.org", code),
        )
        // Trailing slash of the base does not double up.
        assertEquals(
            "https://list.example.org/wek/#$grouped",
            ShareLinks.buildLink("https://list.example.org/wek/", code),
        )
    }

    @Test
    fun parsePlainCodeKeepsConfiguredServer() {
        assertEquals(JoinTarget.Direct(null, code), ShareLinks.parse(grouped))
        assertEquals(JoinTarget.Direct(null, code), ShareLinks.parse("  $code "))
    }

    @Test
    fun parseCustomSchemeUsesApiParameter() {
        assertEquals(
            JoinTarget.Direct("https://list.example.org/wek", code),
            ShareLinks.parse("shoppinglist://join?api=https%3A%2F%2Flist.example.org%2Fwek#$grouped"),
        )
        // Trailing slash of the api parameter is dropped.
        assertEquals(
            JoinTarget.Direct("http://192.168.1.10:8080", code),
            ShareLinks.parse("shoppinglist://join?api=http%3A%2F%2F192.168.1.10%3A8080%2F#$code"),
        )
    }

    @Test
    fun parseCustomSchemeWithoutApiKeepsConfiguredServer() {
        assertEquals(JoinTarget.Direct(null, code), ShareLinks.parse("shoppinglist://join#$code"))
    }

    @Test
    fun parseCustomSchemeRejectsNonHttpApi() {
        assertNull(ShareLinks.parse("shoppinglist://join?api=javascript%3Aalert(1)#$code"))
    }

    @Test
    fun parseOtherHostNeedsInfoLookupOnBase() {
        assertEquals(
            JoinTarget.Lookup("https://list.example.org", code),
            ShareLinks.parse("https://list.example.org/#$grouped"),
        )
        assertEquals(
            JoinTarget.Lookup("https://example.org/wek", code),
            ShareLinks.parse("https://example.org/wek/#$grouped"),
        )
        assertEquals(
            JoinTarget.Lookup("http://192.168.1.10:8080", code),
            ShareLinks.parse("http://192.168.1.10:8080#$code"),
        )
    }

    @Test
    fun parseRejectsInvalidInput() {
        assertNull(ShareLinks.parse(""))
        assertNull(ShareLinks.parse("hello"))
        assertNull(ShareLinks.parse("https://list.example.org/"))
        assertNull(ShareLinks.parse("https://list.example.org/#tooshort"))
        assertNull(ShareLinks.parse("ftp://example.org/#$code"))
        assertNull(ShareLinks.parse("shoppinglist://other#$code"))
    }

    @Test
    fun parseFindsLinkInsidePastedShareText() {
        assertEquals(
            JoinTarget.Lookup("https://list.example.org", code),
            ShareLinks.parse("Join our shopping list “Family” in ShoppingList: https://list.example.org/#$grouped"),
        )
        assertEquals(
            JoinTarget.Lookup("https://list.example.org", code),
            ShareLinks.parse("Komm in unsere Einkaufsliste „Familie“ bei ShoppingList: https://list.example.org/#$grouped\n"),
        )
        assertEquals(
            JoinTarget.Direct("https://list.example.org", code),
            ShareLinks.parse("open shoppinglist://join?api=https%3A%2F%2Flist.example.org#$code please"),
        )
        assertNull(ShareLinks.parse("Join our list: https://list.example.org/"))
    }

    @Test
    fun shareLinkFallsBackToApiUrl() {
        // /info not loaded yet (offline): the API URL is the share base.
        val own = UiState(screen = Screen.LIST, apiUrl = "http://192.168.1.10:8080", userName = "a", code = code)
        assertEquals("http://192.168.1.10:8080/#$grouped", own.shareLink)
        // share_url from /info wins.
        val configured = own.copy(info = ServerInfo(shareUrl = "https://s.example.org"))
        assertEquals("https://s.example.org/#$grouped", configured.shareLink)
    }

    @Test
    fun serverWithoutSchemeTriesHttpsThenHttp() {
        // Public names: https only. Plain http is for the local network.
        assertEquals(
            listOf("https://einkauf.example.org"),
            ShareLinks.serverCandidates(" einkauf.example.org/ "),
        )
        assertEquals(
            listOf("https://nas.local", "http://nas.local"),
            ShareLinks.serverCandidates("nas.local"),
        )
        assertEquals(
            listOf("https://192.168.1.10:8080/wek", "http://192.168.1.10:8080/wek"),
            ShareLinks.serverCandidates("192.168.1.10:8080/wek"),
        )
    }

    @Test
    fun cleartextOnlyForLocalHosts() {
        val local = listOf(
            "localhost", "127.0.0.1", "10.0.2.2", "172.16.0.5", "172.31.255.1", "192.168.1.10",
            "169.254.1.1", "100.64.0.1", "nas", "nas.local", "[::1]", "[fd12:3456::1]", "[fe80::1]",
        )
        for (h in local) assertEquals(h, true, ShareLinks.isLocalHost(h))
        val public = listOf(
            "example.org", "172.32.0.1", "172.15.0.1", "192.169.1.1", "8.8.8.8", "100.128.0.1",
            "[2001:db8::1]", "300.1.1.1", "local.example.org",
        )
        for (h in public) assertEquals(h, false, ShareLinks.isLocalHost(h))
        assertEquals(null, ShareLinks.serverCandidates("http://example.org"))
        assertEquals(null, ShareLinks.parse("http://example.org/#" + "0".repeat(26)))
        assertEquals(null, ShareLinks.httpUrl("http://8.8.8.8:8080"))
        assertEquals("https://8.8.8.8:8080", ShareLinks.httpUrl("https://8.8.8.8:8080"))
    }

    @Test
    fun serverWithSchemeIsKept() {
        assertEquals(listOf("http://192.168.1.10:8080"), ShareLinks.serverCandidates("http://192.168.1.10:8080/"))
        assertEquals(listOf("https://einkauf.example.org"), ShareLinks.serverCandidates("https://einkauf.example.org"))
    }

    @Test
    fun serverRejectsUnusableInput() {
        assertNull(ShareLinks.serverCandidates(""))
        assertNull(ShareLinks.serverCandidates("   "))
        assertNull(ShareLinks.serverCandidates("ftp://example.org"))
        assertNull(ShareLinks.serverCandidates("not a host"))
    }

    @Test
    fun lookupBaseDropsQuery() {
        assertEquals(
            JoinTarget.Lookup("https://list.example.org/wek", code),
            ShareLinks.parse("https://list.example.org/wek/?utm=chat&x=1#$grouped"),
        )
        assertEquals(
            JoinTarget.Lookup("http://192.168.1.10:8080", code),
            ShareLinks.parse("http://192.168.1.10:8080/?a=b#$code"),
        )
    }

    @Test
    fun fragmentIsPercentDecoded() {
        val encoded = grouped.replace("-", "%2D").replaceFirst("%2D", "%20")
        assertEquals(
            JoinTarget.Lookup("https://list.example.org", code),
            ShareLinks.parse("https://list.example.org/#$encoded"),
        )
        assertEquals(
            JoinTarget.Direct("https://list.example.org", code),
            ShareLinks.parse("shoppinglist://join?api=https%3A%2F%2Flist.example.org#$encoded"),
        )
    }

    @Test
    fun linkRoundTrip() {
        val link = ShareLinks.buildLink("https://list.example.org/wek", code)
        assertEquals(JoinTarget.Lookup("https://list.example.org/wek", code), ShareLinks.parse(link))
    }

    private val token = "0123456789abcdefghjkmnpqrs"

    @Test fun bundleLinkRoundTrip() {
        val link = ShareLinks.buildBundleLink("https://share.example/", token)
        assertEquals("https://share.example/#b$token", link)
        assertEquals(BundleTarget(null, "https://share.example", token), ShareLinks.parseBundle(link))
    }

    @Test fun bundleDeepLinkCarriesApi() {
        val link = "shoppinglist://join?api=https%3A%2F%2Fapi.example#b$token"
        assertEquals(BundleTarget("https://api.example", null, token), ShareLinks.parseBundle(link))
    }

    @Test fun bundleInsideShareText() {
        val text = "Tritt unseren Einkaufslisten bei: Food, Clothes: https://x.example/#B${token.uppercase()}."
        assertEquals(token, ShareLinks.parseBundle(text)?.token)
    }

    @Test fun bundleAndCodeAreDistinct() {
        assertNull(ShareLinks.parse("https://x.example/#b$token"))
        assertNull(ShareLinks.parseBundle("https://x.example/#$token"))
        assertNull(ShareLinks.parseBundle("b$token"))
    }
}
