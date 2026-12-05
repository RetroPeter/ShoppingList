package com.retropeter.shoppinglist.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerLabelTest {
    @Test
    fun httpsShowsHostAndPath() {
        assertEquals("list.example.org", serverLabel("https://list.example.org"))
        assertEquals("list.example.org/wek", serverLabel("https://list.example.org/wek/"))
    }

    @Test
    fun cleartextShowsScheme() {
        assertEquals("http://192.168.1.10:8080", serverLabel("http://192.168.1.10:8080"))
        assertEquals("http://nas.local:8080/api", serverLabel("http://nas.local:8080/api"))
    }
}
