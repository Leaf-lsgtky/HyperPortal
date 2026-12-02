package dev.dragshare.catcher;

public final class CaptureTimingTest {

    public static void main(String[] args) {
        testAnchorDelayTiming();
        testViewDriftCheck();
        testAnchorModeDecisions();
        testParseRuleRowForPackage();
        testImmediateShadowAndDimPolicy();
        System.out.println("CaptureTimingTest PASSED");
    }

    private static void testAnchorDelayTiming() {
        assertEquals(260, CaptureTiming.computeAnchorDelayMs(400, 400), "default 400/400 delay");
        assertEquals(260, CaptureTiming.computeAnchorDelayMs(400, 700), "long user duration caps below app 400ms");
        assertEquals(280, CaptureTiming.computeAnchorDelayMs(500, 600), "500/600 delay");
        assertEquals(163, CaptureTiming.computeAnchorDelayMs(400, 250), "short 250ms user duration");
        assertTrue(CaptureTiming.computeAnchorDelayMs(400, 250) < 250, "must fire before 250ms");
        assertTrue(CaptureTiming.computeAnchorDelayMs(400, 150) < 150, "must fire before 150ms");
        assertEquals(25, CaptureTiming.computeAnchorDelayMs(50, 400), "tiny timeout fallback");
        assertEquals(260, CaptureTiming.computeAnchorDelayMs(0, 0), "non-positive defaults to 400/400");
    }

    private static void testViewDriftCheck() {
        assertTrue(!CaptureTiming.hasViewDrifted(100, 200, 104, 196, 8), "within drift budget");
        assertTrue(CaptureTiming.hasViewDrifted(100, 200, 100, 240, 8), "vertical auto-scroll drift");
        assertTrue(CaptureTiming.hasViewDrifted(100, 200, 120, 200, 8), "horizontal drift");
    }

    private static void testAnchorModeDecisions() {
        assertEquals(
                CaptureTiming.AnchorMode.USE_LIVE,
                CaptureTiming.decideAnchorMode(false, true, true, true, true, true, true),
                "no anchor -> USE_LIVE");
        assertEquals(
                CaptureTiming.AnchorMode.USE_LIVE,
                CaptureTiming.decideAnchorMode(true, false, false, false, true, false, true),
                "no anomaly -> USE_LIVE");
        assertEquals(
                CaptureTiming.AnchorMode.USE_REDIRECTED_ANCHOR,
                CaptureTiming.decideAnchorMode(true, false, true, false, true, false, true),
                "same-window menu overlay with intact view -> redirect");
        assertEquals(
                CaptureTiming.AnchorMode.USE_REDIRECTED_ANCHOR,
                CaptureTiming.decideAnchorMode(true, true, false, false, true, false, true),
                "popup/dialog window opened over intact view -> redirect");
        assertEquals(
                CaptureTiming.AnchorMode.USE_REDIRECTED_ANCHOR,
                CaptureTiming.decideAnchorMode(true, false, false, true, true, false, true),
                "list auto-scrolled but anchored view still usable -> redirect");
        assertEquals(
                CaptureTiming.AnchorMode.USE_SNAPSHOT_VALUE,
                CaptureTiming.decideAnchorMode(true, true, true, false, false, false, true),
                "anchored view detached/covered unconditionally -> snapshot");
        assertEquals(
                CaptureTiming.AnchorMode.USE_SNAPSHOT_VALUE,
                CaptureTiming.decideAnchorMode(true, false, false, false, true, true, true),
                "in-place text mutation / WebView 400ms select -> snapshot");
        assertEquals(
                CaptureTiming.AnchorMode.USE_REDIRECTED_ANCHOR,
                CaptureTiming.decideAnchorMode(true, false, false, false, true, true, false),
                "mutated without usable snapshot -> redirect if view usable");
    }

    private static void testParseRuleRowForPackage() {
        String prefix = "com.tencent.mm|";
        assertNull(CaptureTiming.parseRuleRowForPackage("com.sina.weibo|a|text|b", prefix), "wrong package skipped");
        assertNull(CaptureTiming.parseRuleRowForPackage("com.tencent.mm.plugin|a|text|b", prefix), "prefix boundary enforced");

        String[] shortRow = CaptureTiming.parseRuleRowForPackage("com.tencent.mm|ChattingUI|text|MMNeat7extView", prefix);
        assertTrue(shortRow != null && shortRow.length == 10, "exact 10 columns padded");
        assertEquals("com.tencent.mm", shortRow[0], "col 0 pkg");
        assertEquals("ChattingUI", shortRow[1], "col 1 activity");
        assertEquals("text", shortRow[2], "col 2 type");
        assertEquals("MMNeat7extView", shortRow[3], "col 3 name");
        assertEquals("", shortRow[4], "col 4 padded");
        assertEquals("", shortRow[9], "col 9 padded");

        String[] fullRow = CaptureTiming.parseRuleRowForPackage(
                "com.tencent.mm|ChattingUI|image|ImageView|FrameLayout|||EllipsizeLayout||t", prefix);
        assertTrue(fullRow != null, "full row parsed");
        assertEquals("", fullRow[5], "empty middle col 5");
        assertEquals("EllipsizeLayout", fullRow[7], "col 7 uncle");
        assertEquals("", fullRow[8], "empty col 8");
        assertEquals("t", fullRow[9], "col 9 flags");
    }

    private static void testImmediateShadowAndDimPolicy() {
        assertTrue(!CaptureTiming.shouldStartDragImmediately(false, false),
                "default mode waits for drag circle exit");
        assertTrue(CaptureTiming.shouldStartDragImmediately(false, true),
                "default mode starts when moved outside circle");
        assertTrue(CaptureTiming.shouldStartDragImmediately(true, false),
                "immediate mode starts drag without movement");
        assertTrue(CaptureTiming.shouldStartDragImmediately(true, true),
                "immediate mode also starts when already moved");

        assertTrue(CaptureTiming.shouldDimShadow(false, false, true),
                "default mode dims whenever inside circle");
        assertTrue(!CaptureTiming.shouldDimShadow(false, true, false),
                "default mode vivid outside circle");
        assertTrue(!CaptureTiming.shouldDimShadow(true, false, true),
                "immediate mode starts vivid while still inside initial circle");
        assertTrue(!CaptureTiming.shouldDimShadow(true, true, false),
                "immediate mode vivid outside circle");
        assertTrue(CaptureTiming.shouldDimShadow(true, true, true),
                "immediate mode dims on re-entry after leaving circle");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertNull(Object actual, String msg) {
        if (actual != null) {
            throw new AssertionError(msg + ": expected null but got " + actual);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }
}
