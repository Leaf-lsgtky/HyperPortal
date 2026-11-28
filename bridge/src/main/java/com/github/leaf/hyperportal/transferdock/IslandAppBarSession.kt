// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.leaf.hyperportal.transferdock

/** A terminal session cannot be revived by delayed position broadcasts. */
internal class IslandAppBarSession {
    enum class Phase { IDLE, HINT, EXPANDING, EXPANDED, FINISHED }
    var phase = Phase.IDLE
        private set
    val active get() = phase == Phase.HINT || phase == Phase.EXPANDING || phase == Phase.EXPANDED

    fun prepare() { phase = Phase.IDLE }
    fun begin(): Boolean {
        if (phase != Phase.IDLE) return false
        phase = Phase.HINT
        return true
    }
    fun requestExpansion(): Boolean {
        if (phase != Phase.HINT) return false
        phase = Phase.EXPANDING
        return true
    }
    fun expanded() {
        if (active) phase = Phase.EXPANDED
    }
    fun expansionFailed() {
        if (phase == Phase.EXPANDING) phase = Phase.HINT
    }
    fun claimDrop(validTarget: Boolean): Boolean {
        val accept = phase == Phase.EXPANDED && validTarget
        phase = Phase.FINISHED
        return accept
    }
    fun finish() { phase = Phase.FINISHED }
}
