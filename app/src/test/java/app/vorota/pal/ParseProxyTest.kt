package app.vorota.pal

import java.net.InetSocketAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParseProxyTest {
    @Test
    fun `адрес из local_properties разбирается`() {
        val a = parseProxy(" 192.0.2.200:3128 ")!!.address() as InetSocketAddress
        assertEquals("192.0.2.200", a.address.hostAddress)
        assertEquals(3128, a.port)
    }

    @Test
    fun `пусто или мусор — резервного пути нет`() {
        for (raw in listOf("", " ", "192.0.2.1", "192.0.2.1:", "192.0.2.300:3128", "192.0.2.1:0", "192.0.2.1:99999", "host:3128")) {
            assertNull(raw, parseProxy(raw))
        }
    }
}
