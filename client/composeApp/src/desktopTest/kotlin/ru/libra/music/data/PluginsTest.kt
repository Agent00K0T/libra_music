package ru.libra.music.data

import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginsTest {
    @Test
    fun `catalog selects common and platform packages for each application`() {
        val catalog = json.decodeFromString<PluginCatalog>("""{"plugins":[
            {"id":"shared","type":"common","protocol":1,"server":true,"clients":["android","linux"]},
            {"id":"phone","type":"platform","protocol":1,"server":false,"clients":["android"]},
            {"id":"backend","type":"server","protocol":1,"server":true,"clients":[]}
        ]}""")
        assertEquals(listOf("shared", "phone"), catalog.forClient("android").map { it.id })
        assertEquals(listOf("shared"), catalog.forClient("linux").map { it.id })
        assertTrue(catalog.plugins.single { it.id == "backend" }.server)
    }

    @Test
    fun `plugin identifiers and methods cannot escape the request path`() {
        assertTrue(validPluginId("apple-1"))
        assertTrue(validPluginMethod("apple.search.albums"))
        assertFalse(validPluginId("../apple"))
        assertFalse(validPluginId("Apple"))
        assertFalse(validPluginMethod("read/other"))
        assertFalse(validPluginMethod(""))
    }
}
