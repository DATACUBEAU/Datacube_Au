package au.datacube.app.data.rag

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

object DenseVectorCodec {
    fun encode(source: FloatArray): ByteArray {
        require(source.isNotEmpty() && source.size <= 4096) { "Invalid embedding dimension." }
        require(source.all { it.isFinite() }) { "Non-finite embedding values." }
        val buffer = ByteBuffer.allocate(source.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        source.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    fun decode(bytes: ByteArray, dimension: Int): FloatArray {
        require(dimension in 1..4096 && bytes.size == dimension * 4) { "Corrupt embedding bytes." }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(dimension) { buffer.float }.also {
            require(it.all(Float::isFinite)) { "Non-finite stored embedding." }
        }
    }

    internal class PackedScorer(private val query: FloatArray) {
        private val queryNorm = query.sumOf { it.toDouble() * it.toDouble() }
        init { require(query.isNotEmpty() && query.all { it.isFinite() }) }
        fun score(bytes: ByteArray, dimension: Int): Double {
            require(dimension == query.size && dimension in 1..4096 && bytes.size == dimension * 4)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var dot = 0.0
            var norm = 0.0
            for (i in query.indices) {
                val value = buffer.float.toDouble()
                require(value.isFinite())
                dot += query[i].toDouble() * value
                norm += value * value
            }
            if (queryNorm == 0.0 || norm == 0.0) return 0.0
            return (dot / sqrt(queryNorm * norm)).coerceIn(-1.0, 1.0)
        }
    }

    fun cosine(first: FloatArray, second: FloatArray): Double {
        require(first.isNotEmpty() && first.size == second.size) { "Mismatched embedding sizes." }
        var dot = 0.0
        var normFirst = 0.0
        var normSecond = 0.0
        first.indices.forEach { i ->
            val a = first[i].toDouble()
            val b = second[i].toDouble()
            require(a.isFinite() && b.isFinite())
            dot += a * b
            normFirst += a * a
            normSecond += b * b
        }
        if (normFirst == 0.0 || normSecond == 0.0) return 0.0
        return (dot / sqrt(normFirst * normSecond)).coerceIn(-1.0, 1.0)
    }
}
