package com.luma.camera.core.graphics

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class OffscreenGlSessionTest {

    @Test
    fun lifecycleCreatesContextOnceAndReusesAcrossRenders() {
        val lc = OffscreenGlSessionLifecycle()
        assertEquals(OffscreenGlState.COLD, lc.state)

        // First render creates EGL context & compiles shaders once.
        assertTrue(lc.prepareForRender())
        lc.recordFboAllocation()
        lc.recordRenderCompleted(12L)

        // Subsequent renders reuse context & compiled shaders without recompiling.
        assertFalse(lc.prepareForRender())
        lc.recordRenderCompleted(4L)
        assertFalse(lc.prepareForRender())
        lc.recordRenderCompleted(3L)

        val stats = lc.snapshot()
        assertEquals(OffscreenGlState.READY, stats.state)
        assertEquals(1, stats.contextCreations)
        assertEquals(1, stats.programCompiles)
        assertEquals(3, stats.rendersCompleted)
        assertEquals(1, stats.fboAllocations)
        assertEquals(3L, stats.lastRenderDurationMs)
    }

    @Test
    fun nonAggressiveTrimPreservesContextWhileAggressiveTrimTriggersRecreation() {
        val lc = OffscreenGlSessionLifecycle()
        assertTrue(lc.prepareForRender())
        lc.recordRenderCompleted(10L)

        // Non-aggressive trim (UI hidden / editor closed) keeps context warm.
        lc.recordTrim(aggressive = false)
        assertEquals(OffscreenGlState.TRIMMED, lc.state)
        assertFalse(lc.prepareForRender())
        assertEquals(1, lc.contextCreations)

        // Aggressive trim (background / critical memory) destroys context.
        lc.recordTrim(aggressive = true)
        assertEquals(OffscreenGlState.RELEASED, lc.state)
        assertTrue(lc.prepareForRender())
        assertEquals(2, lc.contextCreations)
        assertEquals(2, lc.programCompiles)
    }

    @Test
    fun releaseAndContextRecoveryRecreateCleanlyOnNextRender() {
        val lc = OffscreenGlSessionLifecycle()
        assertTrue(lc.prepareForRender())
        lc.recordRenderCompleted(8L)

        // Context loss marks recovery and forces recreation on next call.
        lc.recordContextRecovery()
        assertEquals(OffscreenGlState.COLD, lc.state)
        assertTrue(lc.prepareForRender())
        assertEquals(1, lc.contextRecoveries)
        assertEquals(2, lc.contextCreations)

        // Explicit release tears down; reusing later recreates cleanly.
        lc.recordRelease()
        assertEquals(OffscreenGlState.RELEASED, lc.state)
        assertEquals(1, lc.releaseCount)
        assertTrue(lc.prepareForRender())
        assertEquals(3, lc.contextCreations)
    }

    @Test
    fun serializedMutexPreventsConcurrentRenderOverlap() = runBlocking {
        val mutex = Mutex()
        val inFlight = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val completed = AtomicInteger(0)

        coroutineScope {
            (1..12).map {
                async {
                    mutex.withLock {
                        val active = inFlight.incrementAndGet()
                        maxConcurrent.updateAndGet { prev -> maxOf(prev, active) }
                        delay(5L)
                        completed.incrementAndGet()
                        inFlight.decrementAndGet()
                    }
                }
            }.awaitAll()
        }

        assertEquals(12, completed.get())
        assertEquals(1, maxConcurrent.get())
    }

    @Test
    fun grainRepeatSamplingMatchesGlRepeatWrapSeamlessly() {
        val size = 32
        val table = GrainTextureGenerator.generateLuminanceBytes(size = size, seed = 42)
        val base = CpuFilterFallback.sampleGrainRepeat(table, size, 0.25f, 0.75f)
        val wrappedPos = CpuFilterFallback.sampleGrainRepeat(table, size, 3.25f, 2.75f)
        val wrappedNeg = CpuFilterFallback.sampleGrainRepeat(table, size, -1.75f, -0.25f)

        assertEquals(base, wrappedPos, 1e-5f)
        assertEquals(base, wrappedNeg, 1e-5f)
    }
}
