package ru.libra.music.data

import kotlin.test.Test
import kotlin.test.assertEquals

class ServersTest {
    @Test
    fun `addresses are normalized and duplicates removed`() {
        assertEquals(listOf("https://example.org", "http://example.org:4534"),
            Servers.parse(" example.org/ \nhttps://example.org\n\nhttp://example.org:4534/"))
    }

    @Test
    fun `addresses from another server are not used`() {
        val group = listOf("https://one.example", "https://two.example")
        assertEquals(group, Servers.addressesFor("https://two.example/", group))
        assertEquals(emptyList(), Servers.addressesFor("https://other.example", group))
    }
}
