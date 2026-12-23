package io.github.pr0zak.avinoxsync.ride

/** Condenses a ride's samples into at most n evenly sized groups, so long rides stay fast to draw. */
object Buckets {
    /** First sample of group [b] when [size] samples are split into [n]; whole-number math, so no sample is lost. */
    fun start(b: Int, size: Int, n: Int): Int = (b.toLong() * size / n).toInt()

    /** Average of the known values per group, null where there are none. */
    fun average(v: List<Float?>, n: Int): List<Float?> =
        condense(v, n) { s -> if (s.isEmpty()) null else s.average().toFloat() }

    /** Most frequent known value per group, for whole-number states such as the gear. */
    fun mostUsed(v: List<Float?>, n: Int): List<Float?> =
        condense(v, n) { s -> s.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key }

    private fun condense(v: List<Float?>, n: Int, pick: (List<Float>) -> Float?): List<Float?> =
        if (v.size <= n) v
        else (0 until n).map { b -> pick(v.subList(start(b, v.size, n), start(b + 1, v.size, n)).filterNotNull()) }
}
