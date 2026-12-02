package dev.dragshare.catcher;

/**
 * Pure-Java timing, drift decision, and single-package rule parsing helpers
 * for Stage-1 pre-long-press anchor capture and Stage-2 anomaly handling.
 */
public final class CaptureTiming {

    public enum AnchorMode {
        /** No menu/drift/mutation anomaly detected; extract live at Stage 2. */
        USE_LIVE,
        /** An overlay or scroll shifted hit testing, but anchored view is intact; extract at redirected coords. */
        USE_REDIRECTED_ANCHOR,
        /** Anchored view disappeared or mutated in place; use Stage-1 snapshot value. */
        USE_SNAPSHOT_VALUE
    }

    public static final int RULE_COLUMN_COUNT = 10;

    private CaptureTiming() {
    }

    /**
     * Computes when Stage-1 lightweight anchor capture should fire relative to ACTION_DOWN.
     * Fires well after the initial touch dispatch settles {@code mFirstTouchTarget} and
     * strictly before either the app's stock long-press menu or HyperPortal's long press triggers.
     */
    public static int computeAnchorDelayMs(int appLongPressTimeoutMs, int userLongPressDurationMs) {
        int appMs = appLongPressTimeoutMs > 0 ? appLongPressTimeoutMs : 400;
        int userMs = userLongPressDurationMs > 0 ? userLongPressDurationMs : 400;
        int deadline = Math.min(appMs, userMs);
        if (deadline <= 60) {
            return Math.max(20, deadline / 2);
        }
        int target = Math.round(deadline * 0.65f);
        int minDelay = Math.min(120, Math.max(40, deadline / 3));
        int maxDelay = Math.max(minDelay, Math.min(280, deadline - 60));
        return Math.max(minDelay, Math.min(maxDelay, target));
    }

    /**
     * Returns true when the anchored view's screen top-left moved farther than {@code maxDriftPx}
     * between Stage-1 capture and Stage-2 long-press firing (e.g., list auto-scroll).
     */
    public static boolean hasViewDrifted(
            int anchorLeft, int anchorTop, int nowLeft, int nowTop, int maxDriftPx) {
        int limit = Math.max(0, maxDriftPx);
        return Math.abs(nowLeft - anchorLeft) > limit
                || Math.abs(nowTop - anchorTop) > limit;
    }

    /**
     * Decides whether Stage-2 extraction can run normally at the live pointer, must redirect to the
     * Stage-1 anchored view's current screen coordinates, or must fall back to the Stage-1 snapshot.
     */
    public static AnchorMode decideAnchorMode(
            boolean hasAnchor,
            boolean windowChanged,
            boolean hitReplaced,
            boolean viewDrifted,
            boolean anchorUsable,
            boolean anchorContentMutated,
            boolean hasSnapshotValue) {
        if (!hasAnchor) {
            return AnchorMode.USE_LIVE;
        }
        if (!windowChanged && !hitReplaced && !viewDrifted && !anchorContentMutated) {
            return AnchorMode.USE_LIVE;
        }
        if (anchorContentMutated) {
            if (hasSnapshotValue) {
                return AnchorMode.USE_SNAPSHOT_VALUE;
            }
            return anchorUsable ? AnchorMode.USE_REDIRECTED_ANCHOR : AnchorMode.USE_LIVE;
        }
        if (anchorUsable) {
            return AnchorMode.USE_REDIRECTED_ANCHOR;
        }
        return hasSnapshotValue ? AnchorMode.USE_SNAPSHOT_VALUE : AnchorMode.USE_LIVE;
    }

    /**
     * Returns true when a recognized long press should start system drag (and show the drag shadow)
     * immediately without waiting for the pointer to leave the drag circle.
     */
    public static boolean shouldStartDragImmediately(
            boolean immediateDragShadow, boolean movedSinceDown) {
        return immediateDragShadow || movedSinceDown;
    }

    /**
     * Determines whether the drag shadow should appear dimmed while inside the drag circle.
     * When {@code immediateDragShadow} is enabled, the shadow starts vivid in place and only dims
     * if the user leaves the circle and later brings it back inside to cancel.
     */
    public static boolean shouldDimShadow(
            boolean immediateDragShadow, boolean leftDragCircle, boolean insideDragCircle) {
        return insideDragCircle && (!immediateDragShadow || leftDragCircle);
    }

    /**
     * Zero-regex parser for {@link DragRules} rows matching a single {@code "<pkg>|"} prefix.
     * Returns a 10-element column array or {@code null} if {@code row} belongs to another package.
     */
    public static String[] parseRuleRowForPackage(String row, String pkgPrefix) {
        if (row == null || pkgPrefix == null || pkgPrefix.isEmpty() || !row.startsWith(pkgPrefix)) {
            return null;
        }
        String[] parts = new String[RULE_COLUMN_COUNT];
        int start = 0;
        int len = row.length();
        for (int col = 0; col < RULE_COLUMN_COUNT - 1; col++) {
            int sep = row.indexOf('|', start);
            if (sep < 0) {
                parts[col] = row.substring(start);
                for (int rem = col + 1; rem < RULE_COLUMN_COUNT; rem++) {
                    parts[rem] = "";
                }
                return parts;
            }
            parts[col] = row.substring(start, sep);
            start = sep + 1;
        }
        if (start <= len) {
            int extraSep = row.indexOf('|', start);
            parts[RULE_COLUMN_COUNT - 1] =
                    extraSep >= 0 ? row.substring(start, extraSep) : row.substring(start);
        } else {
            parts[RULE_COLUMN_COUNT - 1] = "";
        }
        return parts;
    }
}
