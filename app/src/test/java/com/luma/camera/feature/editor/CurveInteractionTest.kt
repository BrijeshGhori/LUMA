package com.luma.camera.feature.editor

import com.luma.camera.core.graphics.ProColorMath
import com.luma.camera.domain.model.CurveChannel
import com.luma.camera.domain.model.CurvePoint
import com.luma.camera.domain.model.RgbCurves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurveInteractionTest {

    @Test
    fun coordinateMappingInvertsYAxisAndClampsBounds() {
        val w = 300f
        val h = 150f

        val bottomLeft = CurveInteractionHelper.canvasToNormalized(0f, h, w, h)
        assertEquals(0f, bottomLeft.x, 1e-4f)
        assertEquals(0f, bottomLeft.y, 1e-4f)

        val topRight = CurveInteractionHelper.canvasToNormalized(w, 0f, w, h)
        assertEquals(1f, topRight.x, 1e-4f)
        assertEquals(1f, topRight.y, 1e-4f)

        val center = CurveInteractionHelper.canvasToNormalized(w * 0.5f, h * 0.25f, w, h)
        assertEquals(0.5f, center.x, 1e-4f)
        assertEquals(0.75f, center.y, 1e-4f)

        val (cx, cy) = CurveInteractionHelper.normalizedToCanvas(center, w, h)
        assertEquals(w * 0.5f, cx, 1e-3f)
        assertEquals(h * 0.25f, cy, 1e-3f)

        val clamped = CurveInteractionHelper.canvasToNormalized(-40f, 999f, w, h)
        assertEquals(0f, clamped.x, 1e-4f)
        assertEquals(0f, clamped.y, 1e-4f)
    }

    @Test
    fun addingAndDraggingMiddlePointBendsLocallyInsteadOfTranslatingLine() {
        val start = RgbCurves.IDENTITY_POINTS
        val (afterInsert, idx) = CurveInteractionHelper.insertControlPoint(start, CurvePoint(0.5f, 0.5f))
        assertEquals(3, afterInsert.size)
        assertEquals(1, idx)

        // Drag middle point upward and left in rapid sequential steps
        val step1 = CurveInteractionHelper.moveControlPoint(afterInsert, idx, CurvePoint(0.45f, 0.68f))
        val step2 = CurveInteractionHelper.moveControlPoint(step1, idx, CurvePoint(0.40f, 0.82f))

        // Endpoints must remain pinned at (0,0) and (1,1)
        assertEquals(0f, step2[0].x, 1e-4f)
        assertEquals(0f, step2[0].y, 1e-4f)
        assertEquals(1f, step2[2].x, 1e-4f)
        assertEquals(1f, step2[2].y, 1e-4f)

        // Moved point updated BOTH X and Y independently
        assertEquals(0.40f, step2[1].x, 1e-4f)
        assertEquals(0.82f, step2[1].y, 1e-4f)

        val spline = ProColorMath.sampleCurveArray(step2, ProColorMath.CURVE_LUT_SIZE)
        assertEquals(0f, spline[0], 0.01f)
        assertEquals(1f, spline[255], 0.01f)
        // Output at input 0.40 (index ~102) must pass through ~0.82 — strongly bent above diagonal 0.40
        assertEquals(0.82f, spline[102], 0.02f)
        assertTrue("Curve must bend upward locally, not stay a straight line", spline[102] > 0.75f)
    }

    @Test
    fun visualShapesMatchExpectedMonotoneCurves() {
        // 1. Identity: straight diagonal
        val identity = ProColorMath.sampleCurveArray(RgbCurves.IDENTITY_POINTS, 256)
        assertEquals(0f, identity[0], 0.005f)
        assertEquals(0.5f, identity[128], 0.005f)
        assertEquals(1f, identity[255], 0.005f)

        // 2. Shadow lift: lower-left bent up, top-right pinned
        val shadowLift = ProColorMath.sampleCurveArray(
            listOf(CurvePoint(0f, 0.22f), CurvePoint(0.30f, 0.44f), CurvePoint(1f, 1f)),
            256,
        )
        assertEquals(0.22f, shadowLift[0], 0.01f)
        assertTrue(shadowLift[76] > 0.40f)
        assertEquals(1f, shadowLift[255], 0.01f)

        // 3. Highlight reduction: upper-right bent down, bottom-left pinned
        val highReduce = ProColorMath.sampleCurveArray(
            listOf(CurvePoint(0f, 0f), CurvePoint(0.75f, 0.62f), CurvePoint(1f, 0.80f)),
            256,
        )
        assertEquals(0f, highReduce[0], 0.01f)
        assertTrue(highReduce[191] < 0.66f)
        assertEquals(0.80f, highReduce[255], 0.01f)

        // 4. S-curve: shadows down, highlights up
        val sCurve = ProColorMath.sampleCurveArray(
            listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.15f), CurvePoint(0.5f, 0.5f), CurvePoint(0.75f, 0.85f), CurvePoint(1f, 1f)),
            256,
        )
        assertTrue(sCurve[64] < 0.20f)
        assertEquals(0.50f, sCurve[128], 0.02f)
        assertTrue(sCurve[191] > 0.80f)

        // 5. Inverted curve: descending top-left to bottom-right
        val invertedPts = CurveInteractionHelper.moveControlPoint(RgbCurves.IDENTITY_POINTS, 0, CurvePoint(0f, 1f))
            .let { CurveInteractionHelper.moveControlPoint(it, 1, CurvePoint(1f, 0f)) }
        val inverted = ProColorMath.sampleCurveArray(invertedPts, 256)
        assertEquals(1f, inverted[0], 0.01f)
        assertEquals(0.5f, inverted[128], 0.01f)
        assertEquals(0f, inverted[255], 0.01f)
    }

    @Test
    fun preventsDuplicateXAndKeepsOtherPointsAndEndpointsStable() {
        val pts = listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.2f), CurvePoint(0.75f, 0.8f), CurvePoint(1f, 1f))

        // Reject inserting right on top of an existing point
        val (unchanged, rejectedIdx) = CurveInteractionHelper.insertControlPoint(pts, CurvePoint(0.255f, 0.6f))
        assertEquals(-1, rejectedIdx)
        assertEquals(pts, unchanged)

        // Moving middle-left past middle-right is clamped to keep X strictly increasing
        val clamped = CurveInteractionHelper.moveControlPoint(pts, 1, CurvePoint(0.95f, 0.55f))
        assertTrue(clamped[1].x < clamped[2].x)
        assertEquals(0.75f - CurveInteractionHelper.MIN_POINT_GAP, clamped[1].x, 1e-4f)
        assertEquals(pts[0], clamped[0])
        assertEquals(pts[2], clamped[2])
        assertEquals(pts[3], clamped[3])

        // Removing interior point keeps endpoints and remaining interior point
        val removed = CurveInteractionHelper.removeControlPoint(pts, 1)
        assertEquals(listOf(pts[0], pts[2], pts[3]), removed)

        // Removing endpoints is ignored
        assertEquals(pts, CurveInteractionHelper.removeControlPoint(pts, 0))
        assertEquals(pts, CurveInteractionHelper.removeControlPoint(pts, pts.lastIndex))
    }

    @Test
    fun channelsRemainIndependentAndCanvasSplineMatchesLutExactly() {
        val redPts = listOf(CurvePoint(0f, 0f), CurvePoint(0.5f, 0.78f), CurvePoint(1f, 1f))
        val curves = RgbCurves.IDENTITY.withPoints(CurveChannel.RED, redPts)

        assertEquals(RgbCurves.IDENTITY_POINTS, curves.master)
        assertEquals(redPts, curves.red)
        assertEquals(RgbCurves.IDENTITY_POINTS, curves.green)
        assertEquals(RgbCurves.IDENTITY_POINTS, curves.blue)

        val canvasSpline = ProColorMath.sampleCurveArray(redPts, ProColorMath.CURVE_LUT_SIZE)
        val lutBytes = ProColorMath.buildCurveLutRgba(RgbCurves.IDENTITY, 0f, overrideCurves = curves)
        for (i in 0 until ProColorMath.CURVE_LUT_SIZE) {
            val lutVal = (lutBytes[i * 4].toInt() and 0xFF) / 255f
            assertEquals("Mismatch at $i", canvasSpline[i], lutVal, 1f / 255f + 1e-4f)
        }
    }
}
