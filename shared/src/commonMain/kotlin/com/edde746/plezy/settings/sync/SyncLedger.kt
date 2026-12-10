package com.edde746.plezy.settings.sync

/**
 * Computes the next merge base without accidentally acknowledging work which has not reached both sides.
 *
 * A push leaves remote-winning applies at their old base: this device still has its old local value. A pull leaves
 * local-winning pushes at the remote value: the server has not received the local change yet.
 */
object SyncLedger {
    /** Advances the merge base after a successful push. */
    fun afterPush(plan: MergePlan, base: Ledger): Ledger {
        val keep = plan.applies.map { it.key }.toSet()
        val entries = plan.ledger.entries.toMutableMap()
        for (key in keep) {
            val old = base.entries[key]
            if (old == null) entries.remove(key) else entries[key] = old
        }
        return Ledger(entries)
    }

    /** Advances the merge base after a pull, preserving unapplied work. */
    fun afterPull(
        plan: MergePlan,
        base: Ledger,
        remote: RemoteDoc?,
        applied: Set<String>,
        blocked: Set<String>,
    ): Ledger {
        val result = plan.ledger.entries.toMutableMap()
        val remoteEntries = remote?.prefs.orEmpty()
        for (key in plan.pushes.map { it.key }) {
            remoteEntries[key]?.let { result[key] = it } ?: base.entries[key]?.let { result[key] = it }
        }
        for (key in blocked + (plan.applies.map { it.key }.toSet() - applied)) {
            base.entries[key]?.let { result[key] = it } ?: result.remove(key)
        }
        return Ledger(result)
    }
}

/** Backwards-friendly pure helper names used by sync tests. */
fun ledgerAfterPush(plan: MergePlan, base: Ledger): Ledger = SyncLedger.afterPush(plan, base)
/** Backwards-friendly helper for the merge base after a pull. */
fun ledgerAfterPull(plan: MergePlan, base: Ledger, remote: RemoteDoc?, applied: Set<String>, blocked: Set<String>): Ledger =
    SyncLedger.afterPull(plan, base, remote, applied, blocked)
