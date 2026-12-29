package app.vorota.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenGuardTest {
    private var time = 1_000L
    private val guard = OpenGuard { time }

    @Test
    fun `пока ждём ответа и пока горит Открыто, вторая команда не уходит`() {
        assertTrue(guard.start("a"))
        assertTrue(guard.isOpening("a"))
        assertFalse(guard.start("a"))
        guard.finish("a", opened = true)
        assertFalse(guard.isOpening("a"))
        time += OpenGuard.OPENED_HOLD_MS - 1
        assertFalse(guard.start("a"))
        time += 1
        assertTrue(guard.start("a"))
    }

    @Test
    fun `после ошибки можно нажать сразу`() {
        assertTrue(guard.start("a"))
        guard.finish("a", opened = false)
        assertFalse(guard.blocked("a"))
        assertTrue(guard.start("a"))
    }

    @Test
    fun `ошибка не снимает запрет после недавней удачи других ворот и не мешает им`() {
        assertTrue(guard.start("a"))
        guard.finish("a", opened = true)
        assertTrue(guard.start("b"))
        guard.finish("b", opened = false)
        assertTrue(guard.blocked("a"))
        assertFalse(guard.blocked("b"))
    }

    @Test
    fun `из многих нажатий разом проходит одно`() {
        val passed = AtomicInteger()
        val go = CountDownLatch(1)
        val all = List(16) { thread { go.await(); if (guard.start("a")) passed.incrementAndGet() } }
        go.countDown()
        all.forEach { it.join() }
        assertEquals(1, passed.get())
    }
}
