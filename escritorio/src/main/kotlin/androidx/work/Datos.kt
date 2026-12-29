package androidx.work

/** Sustituto de escritorio de androidx.work.Data: pares clave-valor inmutables. */
class Data(val keyValueMap: Map<String, Any?>) {
    fun getLong(k: String, def: Long): Long = (keyValueMap[k] as? Number)?.toLong() ?: def
    fun getInt(k: String, def: Int): Int = (keyValueMap[k] as? Number)?.toInt() ?: def
    fun getFloat(k: String, def: Float): Float = (keyValueMap[k] as? Number)?.toFloat() ?: def
    fun getDouble(k: String, def: Double): Double = (keyValueMap[k] as? Number)?.toDouble() ?: def
    fun getBoolean(k: String, def: Boolean): Boolean = keyValueMap[k] as? Boolean ?: def
    fun getString(k: String): String? = keyValueMap[k] as? String
    fun getLongArray(k: String): LongArray? = keyValueMap[k] as? LongArray
    fun getStringArray(k: String): Array<String>? = @Suppress("UNCHECKED_CAST") (keyValueMap[k] as? Array<String>)
    fun hasKeyWithValueOfType(k: String, c: Class<*>): Boolean = keyValueMap[k]?.let { c.isInstance(it) } ?: false

    class Builder {
        private val m = LinkedHashMap<String, Any?>()
        fun putAll(d: Data) = apply { m.putAll(d.keyValueMap) }
        fun putLong(k: String, v: Long) = apply { m[k] = v }
        fun putInt(k: String, v: Int) = apply { m[k] = v }
        fun putFloat(k: String, v: Float) = apply { m[k] = v }
        fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
        fun putString(k: String, v: String?) = apply { m[k] = v }
        fun build() = Data(m.toMap())
    }

    companion object { @JvmField val EMPTY = Data(emptyMap()) }
}

fun workDataOf(vararg pares: Pair<String, Any?>): Data = Data(pares.toMap())
