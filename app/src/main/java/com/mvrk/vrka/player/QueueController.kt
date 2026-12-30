package com.mvrk.vrka.player

import kotlin.random.Random

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

data class QueueState(
    val items: List<PlayableItem> = emptyList(),
    val currentIndex: Int = -1,
    val upNextCount: Int = 0,
    val loopMode: LoopMode = LoopMode.None,
    val shuffle: Boolean = false,
    val playedIndices: List<Int> = emptyList(),
    val queueId: String? = null,
    val origin: QueueOrigin = QueueOrigin.Unknown,
    val lastChange: QueueChange = QueueChange.Load,
) {
    val currentItem: PlayableItem? get() = items.getOrNull(currentIndex)
}

internal class QueueController(
    private val random: Random = Random.Default,
) {
    var state: QueueState = QueueState()
        private set

    private var plannedShuffleNext: Int? = null
    private var playedPool: MutableSet<Int> = mutableSetOf()
    private val playedSet: MutableSet<Int> = mutableSetOf()

    var orderLock: LoopMode? = null
        set(value) {
            field = value
            plannedShuffleNext = null
            if (value == null) syncPoolFrom(state) else playedPool.clear()
        }

    val effectiveLoopMode: LoopMode get() = orderLock ?: state.loopMode
    val effectiveShuffle: Boolean get() = orderLock == null && state.shuffle
    val hasUpNext: Boolean get() = state.upNextCount > 0

    fun setQueue(
        items: List<PlayableItem>,
        playIndex: Int = 0,
        queueId: String? = null,
    ) {
        plannedShuffleNext = null
        if (items.isEmpty()) {
            playedSet.clear()
            playedPool.clear()
            state = state.copy(
                items = emptyList(),
                currentIndex = -1,
                upNextCount = 0,
                playedIndices = emptyList(),
                queueId = null,
            )
            return
        }
        val idx = playIndex.coerceIn(0, items.lastIndex)
        playedSet.clear()
        playedSet.add(idx)
        val played = listOf(idx)
        playedPool.clear()
        if (effectiveShuffle) {
            for (i in items.indices) if (i != idx) playedPool.add(i)
        }
        state = state.copy(
            items = items.toList(),
            currentIndex = idx,
            upNextCount = 0,
            playedIndices = played,
            queueId = queueId,
        )
    }

    fun add(items: List<PlayableItem>, at: Int? = null) {
        if (items.isEmpty()) return
        val cur = state
        val insertAt = (at ?: cur.items.size).coerceIn(0, cur.items.size)
        val newList = cur.items.toMutableList().apply { addAll(insertAt, items) }
        val delta = items.size
        val shiftedCurrent = if (cur.currentIndex >= 0 && insertAt <= cur.currentIndex) cur.currentIndex + delta else cur.currentIndex
        val insideUpNext = cur.currentIndex >= 0 &&
            insertAt > cur.currentIndex &&
            insertAt <= cur.currentIndex + cur.upNextCount
        val shiftedUpNext = if (insideUpNext) cur.upNextCount + delta else cur.upNextCount
        val shiftedPlayed = shiftInserted(cur.playedIndices, insertAt, delta)
        if (plannedShuffleNext != null && insertAt <= plannedShuffleNext!!) {
            plannedShuffleNext = plannedShuffleNext!! + delta
        }
        if (effectiveShuffle) {
            val shiftedPool = playedPool.map { if (it >= insertAt) it + delta else it }.toMutableSet()
            for (i in insertAt until insertAt + delta) {
                if (!insideUpNext) shiftedPool.add(i)
            }
            playedPool = shiftedPool
        }
        state = cur.copy(
            items = newList,
            currentIndex = shiftedCurrent,
            upNextCount = shiftedUpNext,
            playedIndices = shiftedPlayed,
        )
        playedSet.clear()
        playedSet.addAll(shiftedPlayed)
    }

    fun addNext(items: List<PlayableItem>) {
        if (items.isEmpty()) return
        val cur = state
        if (cur.items.isEmpty() || cur.currentIndex < 0) {
            setQueue(items, 0, cur.queueId)
            return
        }
        val insertAt = (cur.currentIndex + 1 + cur.upNextCount).coerceIn(0, cur.items.size)
        val newList = cur.items.toMutableList().apply { addAll(insertAt, items) }
        val delta = items.size
        val shiftedPlayed = shiftInserted(cur.playedIndices, insertAt, delta)
        if (plannedShuffleNext != null && insertAt <= plannedShuffleNext!!) {
            plannedShuffleNext = plannedShuffleNext!! + delta
        }
        if (effectiveShuffle) {
            playedPool = playedPool.map { if (it >= insertAt) it + delta else it }.toMutableSet()
        }
        state = cur.copy(
            items = newList,
            upNextCount = cur.upNextCount + delta,
            playedIndices = shiftedPlayed,
        )
        playedSet.clear()
        playedSet.addAll(shiftedPlayed)
    }

    fun moveNext(index: Int) {
        val cur = state
        if (index !in cur.items.indices || index == cur.currentIndex) return
        val upStart = cur.currentIndex + 1
        val upEnd = (cur.currentIndex + cur.upNextCount).coerceAtMost(cur.items.lastIndex)
        val target = if (index in upStart..upEnd) {
            upStart
        } else {
            val afterUp = cur.currentIndex + cur.upNextCount + if (index > cur.currentIndex) 0 else 1
            afterUp.coerceIn(0, cur.items.lastIndex)
        }
        move(index, target)
        if (index !in upStart..upEnd) {
            state = state.copy(upNextCount = state.upNextCount + 1)
            playedPool.remove(target)
        }
    }

    fun move(from: Int, to: Int) {
        val size = state.items.size
        require(from in 0 until size && to in 0 until size) { "move out of bounds: from=$from to=$to size=$size" }
        if (from == to) return
        val newIndex = if (from < to) to + 1 else to
        moveRange(from, from + 1, newIndex)
    }

    fun moveRange(fromIndex: Int, toIndex: Int, newIndex: Int) {
        val size = state.items.size
        require(fromIndex in 0 until toIndex && toIndex <= size) { "invalid moveRange($fromIndex, $toIndex) for size=$size" }
        val count = toIndex - fromIndex
        require(newIndex in 0..size && (newIndex <= fromIndex || newIndex >= toIndex)) {
            "invalid moveRange newIndex=$newIndex inside ($fromIndex..$toIndex)"
        }
        val effectiveTarget = if (newIndex > fromIndex) newIndex - count else newIndex
        if (effectiveTarget == fromIndex) return
        val cur = state
        val newList = cur.items.toMutableList()
        val moved = newList.subList(fromIndex, toIndex).toList()
        newList.subList(fromIndex, toIndex).clear()
        newList.addAll(effectiveTarget, moved)

        fun remap(i: Int): Int = when {
            i in fromIndex until toIndex -> effectiveTarget + (i - fromIndex)
            i in effectiveTarget until fromIndex -> i + count
            i in toIndex until effectiveTarget + count -> i - count
            else -> i
        }

        val nextCur = if (cur.currentIndex >= 0) remap(cur.currentIndex) else -1
        val nextUpNext = if (count == 1) {
            val from = fromIndex
            val to = effectiveTarget
            val upStart = cur.currentIndex + 1
            val upEnd = cur.currentIndex + cur.upNextCount
            when {
                cur.currentIndex < 0 -> 0
                from !in upStart..upEnd && to in upStart..upEnd -> cur.upNextCount + 1
                from in upStart..upEnd && to !in upStart..upEnd -> (cur.upNextCount - 1).coerceAtLeast(0)
                else -> cur.upNextCount
            }
        } else {
            val oldCur = cur.currentIndex
            if (oldCur < 0) 0 else {
                val upSet = (oldCur + 1..oldCur + cur.upNextCount).toSet()
                var k = 0
                while (k < newList.size) {
                    val orig = unmap(nextCur + 1 + k, fromIndex, count, effectiveTarget)
                    if (orig in upSet) k++ else break
                }
                k
            }
        }
        val remappedPlayed = cur.playedIndices.map(::remap)
        plannedShuffleNext = plannedShuffleNext?.let(::remap)
        if (effectiveShuffle) {
            playedPool = playedPool.map(::remap).toMutableSet()
        }
        state = cur.copy(
            items = newList,
            currentIndex = nextCur,
            upNextCount = nextUpNext,
            playedIndices = remappedPlayed,
        )
        playedSet.clear()
        playedSet.addAll(remappedPlayed)
    }

    private fun unmap(j: Int, fromIndex: Int, count: Int, effectiveTarget: Int): Int = when {
        j in effectiveTarget until effectiveTarget + count -> fromIndex + (j - effectiveTarget)
        j in effectiveTarget + count until fromIndex + count -> j - count
        j in fromIndex until effectiveTarget -> j + count
        else -> j
    }

    fun removeAt(index: Int): Boolean {
        val size = state.items.size
        require(index in 0 until size) { "removeAt out of bounds: index=$index size=$size" }
        return removeRange(index, index + 1)
    }

    fun removeRange(fromIndex: Int, toIndex: Int): Boolean {
        val size = state.items.size
        require(fromIndex in 0 until toIndex && toIndex <= size) { "invalid removeRange($fromIndex, $toIndex) for size=$size" }
        val cur = state
        val count = toIndex - fromIndex
        val newList = cur.items.toMutableList().apply { subList(fromIndex, toIndex).clear() }
        val removingCurrent = cur.currentIndex in fromIndex until toIndex
        val nextUpNext = if (removingCurrent) {
            0
        } else if (cur.currentIndex >= 0) {
            val upStart = cur.currentIndex + 1
            val upEnd = cur.currentIndex + cur.upNextCount + 1
            val droppedUp = (minOf(toIndex, upEnd) - maxOf(fromIndex, upStart)).coerceAtLeast(0)
            (cur.upNextCount - droppedUp).coerceAtLeast(0)
        } else {
            0
        }
        fun shiftOut(i: Int): Int = if (i >= toIndex) i - count else i
        val keptPlayed = cur.playedIndices.filter { it !in fromIndex until toIndex }.map(::shiftOut)
        plannedShuffleNext = plannedShuffleNext?.takeIf { it !in fromIndex until toIndex }?.let(::shiftOut)
        if (effectiveShuffle) {
            playedPool = playedPool.filter { it !in fromIndex until toIndex }.mapTo(mutableSetOf(), ::shiftOut)
        }
        val nextIndex = when {
            newList.isEmpty() -> -1
            removingCurrent -> fromIndex.coerceAtMost(newList.lastIndex)
            cur.currentIndex >= toIndex -> cur.currentIndex - count
            else -> cur.currentIndex
        }
        val finalPlayed = if (removingCurrent && nextIndex >= 0 && nextIndex !in keptPlayed) {
            keptPlayed + nextIndex
        } else {
            keptPlayed
        }
        state = cur.copy(
            items = newList,
            currentIndex = nextIndex,
            upNextCount = nextUpNext,
            playedIndices = finalPlayed,
        )
        playedSet.clear()
        playedSet.addAll(finalPlayed)
        if (effectiveShuffle && removingCurrent && nextIndex >= 0) playedPool.remove(nextIndex)
        return removingCurrent
    }

    fun clear() {
        plannedShuffleNext = null
        playedSet.clear()
        playedPool.clear()
        state = state.copy(
            items = emptyList(),
            currentIndex = -1,
            upNextCount = 0,
            playedIndices = emptyList(),
            queueId = null,
        )
    }

    fun moveTo(index: Int): Boolean {
        val cur = state
        if (index !in cur.items.indices) return false
        if (index == cur.currentIndex) return false
        plannedShuffleNext = null
        val upStart = cur.currentIndex + 1
        val upEnd = cur.currentIndex + cur.upNextCount
        val newUpNext = if (index in upStart..upEnd) cur.currentIndex + cur.upNextCount - index else 0
        val newPlayed = recordPlayed(cur.playedIndices, index)
        playedPool.remove(index)
        state = cur.copy(
            currentIndex = index,
            upNextCount = newUpNext,
            playedIndices = newPlayed,
        )
        return true
    }

    fun setLoopMode(mode: LoopMode) {
        if (state.loopMode == mode) return
        plannedShuffleNext = null
        state = state.copy(loopMode = mode)
    }

    fun setShuffle(enabled: Boolean) {
        if (state.shuffle == enabled) return
        plannedShuffleNext = null
        val nextState = state.copy(shuffle = enabled)
        state = nextState
        if (orderLock == null) {
            syncPoolFrom(nextState)
            if (enabled && playedPool.isEmpty() && nextState.items.size > 1) {
                val cur = nextState.currentIndex
                playedSet.clear()
                if (cur in nextState.items.indices) playedSet.add(cur)
                syncPoolFrom(nextState)
            }
        }
    }

    fun peekNext(userInitiated: Boolean = false): Int? {
        val cur = state
        val size = cur.items.size
        if (size == 0 || cur.currentIndex < 0) return null
        if (!userInitiated && effectiveLoopMode == LoopMode.One) return cur.currentIndex
        if (cur.upNextCount > 0 && cur.currentIndex + 1 < size) return cur.currentIndex + 1
        if (effectiveShuffle) return pickShuffleNext(cur)
        val seq = cur.currentIndex + 1
        if (seq < size) return seq
        return when (effectiveLoopMode) {
            LoopMode.All -> 0
            LoopMode.None, LoopMode.One -> if (userInitiated && cur.loopMode == LoopMode.One && size > 0) 0 else null
        }
    }

    fun advance(userInitiated: Boolean = false): Int? {
        val next = peekNext(userInitiated) ?: return null
        return commitNext(next)
    }

    fun commitNext(next: Int): Int {
        val cur = state
        plannedShuffleNext = null
        val consumingUpNext = cur.upNextCount > 0 && next == cur.currentIndex + 1
        val newUpNext = if (consumingUpNext) cur.upNextCount - 1 else 0
        val newPlayed = recordPlayed(cur.playedIndices, next)
        playedPool.remove(next)
        state = cur.copy(
            currentIndex = next,
            upNextCount = newUpNext,
            playedIndices = newPlayed,
        )
        return next
    }

    fun previous(): Int? {
        val cur = state
        val size = cur.items.size
        if (size == 0 || cur.currentIndex < 0) return null
        plannedShuffleNext = null
        val target = when {
            effectiveShuffle -> {
                if (cur.playedIndices.size <= 1) return null
                val trimmed = cur.playedIndices.dropLast(1)
                val prev = trimmed.last()
                playedSet.clear()
                playedSet.addAll(trimmed)
                playedPool.add(cur.currentIndex)
                state = cur.copy(
                    currentIndex = prev,
                    upNextCount = 0,
                    playedIndices = trimmed,
                )
                return prev
            }
            cur.currentIndex > 0 -> cur.currentIndex - 1
            effectiveLoopMode == LoopMode.All -> size - 1
            else -> return null
        }
        val newPlayed = recordPlayed(cur.playedIndices, target)
        state = cur.copy(
            currentIndex = target,
            upNextCount = 0,
            playedIndices = newPlayed,
        )
        return target
    }

    private fun pickShuffleNext(cur: QueueState): Int? {
        val existing = plannedShuffleNext
        if (existing != null && existing in cur.items.indices && existing != cur.currentIndex) return existing
        if (playedPool.isEmpty()) {
            if (effectiveLoopMode != LoopMode.All) return null
            if (cur.items.size <= 1) return cur.currentIndex
            for (i in cur.items.indices) if (i != cur.currentIndex) playedPool.add(i)
        }
        val pick = playedPool.elementAt(random.nextInt(playedPool.size))
        plannedShuffleNext = pick
        return pick
    }

    private fun syncPoolFrom(cur: QueueState) {
        playedPool.clear()
        if (!effectiveShuffle) return
        val skip = cur.currentIndex + 1..cur.currentIndex + cur.upNextCount
        for (i in cur.items.indices) {
            if (i !in playedSet && i !in skip) playedPool.add(i)
        }
    }

    private fun recordPlayed(current: List<Int>, index: Int): List<Int> {
        val next = if (playedSet.add(index)) {
            current + index
        } else {
            current.filterNot { it == index } + index
        }
        return next
    }

    private fun shiftInserted(list: List<Int>, insertAt: Int, delta: Int): List<Int> =
        list.map { if (it >= insertAt) it + delta else it }
}
