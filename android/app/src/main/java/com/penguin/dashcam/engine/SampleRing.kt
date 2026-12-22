package com.penguin.dashcam.engine

/** One encoded piece of video or sound. */
class Sample(val isVideo: Boolean, val isKey: Boolean, val timeUs: Long, val data: ByteArray)

/** Remembers the last seconds of encoded video and sound, always beginning with a key frame. */
class SampleRing(private val lengthUs: Long) {
    private val samples = ArrayDeque<Sample>()

    // region samples
    /** Adds a sample and forgets what is older than needed. */
    fun add(sample: Sample) {
        samples.addLast(sample)
        val oldestUs = sample.timeUs - lengthUs
        var nextKey = nextKeyIndex()
        while (nextKey > 0 && samples[nextKey].timeUs <= oldestUs) {
            repeat(nextKey) { samples.removeFirst() }
            nextKey = nextKeyIndex()
        }
    }

    /** Returns all samples from the first key frame on, and empties the ring. */
    fun drain(): List<Sample> {
        val kept = samples.dropWhile { !(it.isVideo && it.isKey) }
        samples.clear()
        return kept
    }

    private fun nextKeyIndex(): Int {
        for (index in 1 until samples.size) {
            if (samples[index].isVideo && samples[index].isKey) return index
        }
        return 0
    }
    // endregion samples
}
