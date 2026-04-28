package com.github.gguf.editor

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

enum class GgufValueType(val id: Int, val displayName: String) {
    UINT8(0, "UINT8"),
    INT8(1, "INT8"),
    UINT16(2, "UINT16"),
    INT16(3, "INT16"),
    UINT32(4, "UINT32"),
    INT32(5, "INT32"),
    FLOAT32(6, "FLOAT32"),
    BOOL(7, "BOOL"),
    STRING(8, "STRING"),
    ARRAY(9, "ARRAY"),
    UINT64(10, "UINT64"),
    INT64(11, "INT64"),
    FLOAT64(12, "FLOAT64");

    companion object {
        fun fromId(id: Int): GgufValueType =
            entries.firstOrNull { it.id == id } ?: error("Unsupported GGUF value type: $id")
    }
}

enum class GgmlQuantizationType(val id: Int, val displayName: String) {
    F32(0, "F32"),
    F16(1, "F16"),
    Q4_0(2, "Q4_0"),
    Q4_1(3, "Q4_1"),
    Q5_0(6, "Q5_0"),
    Q5_1(7, "Q5_1"),
    Q8_0(8, "Q8_0"),
    Q8_1(9, "Q8_1"),
    Q2_K(10, "Q2_K"),
    Q3_K(11, "Q3_K"),
    Q4_K(12, "Q4_K"),
    Q5_K(13, "Q5_K"),
    Q6_K(14, "Q6_K"),
    Q8_K(15, "Q8_K"),
    IQ2_XXS(16, "IQ2_XXS"),
    IQ2_XS(17, "IQ2_XS"),
    IQ3_XXS(18, "IQ3_XXS"),
    IQ1_S(19, "IQ1_S"),
    IQ4_NL(20, "IQ4_NL"),
    IQ3_S(21, "IQ3_S"),
    IQ2_S(22, "IQ2_S"),
    IQ4_XS(23, "IQ4_XS"),
    I8(24, "I8"),
    I16(25, "I16"),
    I32(26, "I32"),
    I64(27, "I64"),
    F64(28, "F64"),
    IQ1_M(29, "IQ1_M"),
    BF16(30, "BF16"),
    TQ1_0(34, "TQ1_0"),
    TQ2_0(35, "TQ2_0");

    companion object {
        fun display(id: Int): String = entries.firstOrNull { it.id == id }?.displayName ?: "UNKNOWN($id)"
    }
}

data class GgufMetadataEntry(
    val key: String,
    val type: GgufValueType,
    var value: Any?,
    val arrayType: GgufValueType? = null
)

data class GgufTensorInfo(
    var name: String,
    val shape: List<ULong>,
    val dtype: Int,
    val offset: ULong
)

data class GgufFile(
    val file: File,
    val version: UInt,
    val littleEndian: Boolean,
    val metadata: MutableList<GgufMetadataEntry>,
    val tensors: MutableList<GgufTensorInfo>,
    val tensorDataOffset: Long
) {
    fun alignment(): Long {
        val value = metadata.firstOrNull { it.key == "general.alignment" }?.value
        return when (value) {
            is UByte -> value.toLong()
            is UShort -> value.toLong()
            is UInt -> value.toLong()
            is ULong -> value.toLong()
            is Byte -> value.toLong()
            is Short -> value.toLong()
            is Int -> value.toLong()
            is Long -> value
            else -> 32L
        }.coerceAtLeast(1L)
    }
}

object GgufIo {

    fun read(file: File): GgufFile {
        RandomAccessFile(file, "r").use { raf ->
            val magic = ByteArray(4)
            raf.readFully(magic)
            if (!magic.contentEquals(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))) {
                error("Not a GGUF file.")
            }

            val versionBytes = ByteArray(4)
            raf.readFully(versionBytes)
            val littleVersion = ByteBuffer.wrap(versionBytes).order(ByteOrder.LITTLE_ENDIAN).int
            val littleEndian = littleVersion in 1..10
            val reader = EndianReader(raf, littleEndian)
            val version = if (littleEndian) littleVersion.toUInt() else {
                ByteBuffer.wrap(versionBytes).order(ByteOrder.BIG_ENDIAN).int.toUInt()
            }

            val tensorCount = reader.u64().toLongExact("tensor count")
            val metadataCount = reader.u64().toLongExact("metadata count")
            val metadata = mutableListOf<GgufMetadataEntry>()

            repeat(metadataCount.toIntExact("metadata count")) {
                val key = reader.string()
                val type = GgufValueType.fromId(reader.u32().toInt())
                val value = reader.value(type)
                val arrayType = if (value is GgufArrayValue) value.elementType else null
                metadata.add(GgufMetadataEntry(key, type, if (value is GgufArrayValue) value.values else value, arrayType))
            }

            val tensors = mutableListOf<GgufTensorInfo>()
            repeat(tensorCount.toIntExact("tensor count")) {
                val name = reader.string()
                val dimensions = reader.u32().toInt()
                val shape = List(dimensions) { reader.u64() }
                val dtype = reader.u32().toInt()
                val offset = reader.u64()
                tensors.add(GgufTensorInfo(name, shape, dtype, offset))
            }

            val alignment = metadata.firstOrNull { it.key == "general.alignment" }?.value.let { value ->
                when (value) {
                    is UInt -> value.toLong()
                    is ULong -> value.toLong()
                    is Int -> value.toLong()
                    is Long -> value
                    else -> 32L
                }.coerceAtLeast(1L)
            }
            val tensorDataOffset = align(raf.filePointer, alignment)
            return GgufFile(file, version, littleEndian, metadata, tensors, tensorDataOffset)
        }
    }

    fun write(source: GgufFile, target: File, deletedTensorIndexes: Set<Int>) {
        val keptTensors = source.tensors.filterIndexed { index, _ -> index !in deletedTensorIndexes }
        val header = HeaderWriter(source.littleEndian)
        header.bytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
        header.u32(source.version)
        header.u64(keptTensors.size.toULong())
        header.u64(source.metadata.size.toULong())
        source.metadata.forEach { entry ->
            header.string(entry.key)
            header.u32(entry.type.id.toUInt())
            header.value(entry)
        }
        keptTensors.forEach { tensor ->
            header.string(tensor.name)
            header.u32(tensor.shape.size.toUInt())
            tensor.shape.forEach { header.u64(it) }
            header.u32(tensor.dtype.toUInt())
            header.u64(tensor.offset)
        }
        header.padTo(source.alignment())

        RandomAccessFile(source.file, "r").use { input ->
            target.outputStream().use { output ->
                output.write(header.toByteArray())
                input.seek(source.tensorDataOffset)
                val outputChannel = java.nio.channels.Channels.newChannel(output)
                var position = source.tensorDataOffset
                val end = input.length()
                while (position < end) {
                    val transferred = input.channel.transferTo(position, end - position, outputChannel)
                    if (transferred <= 0) break
                    position += transferred
                }
            }
        }
    }

    private fun align(value: Long, alignment: Long): Long {
        val remainder = value % alignment
        return if (remainder == 0L) value else value + alignment - remainder
    }
}

private data class GgufArrayValue(val elementType: GgufValueType, val values: List<Any?>)

private class EndianReader(private val raf: RandomAccessFile, littleEndian: Boolean) {
    private val order = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN

    fun u32(): UInt = read(4).order(order).int.toUInt()

    fun u64(): ULong = read(8).order(order).long.toULong()

    fun string(): String {
        val length = u64().toLongExact("string length")
        require(length <= Int.MAX_VALUE) { "String is too large: $length bytes" }
        val bytes = ByteArray(length.toInt())
        raf.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    fun value(type: GgufValueType): Any? = when (type) {
        GgufValueType.UINT8 -> raf.readUnsignedByte().toUByte()
        GgufValueType.INT8 -> raf.readByte()
        GgufValueType.UINT16 -> read(2).order(order).short.toUShort()
        GgufValueType.INT16 -> read(2).order(order).short
        GgufValueType.UINT32 -> u32()
        GgufValueType.INT32 -> read(4).order(order).int
        GgufValueType.FLOAT32 -> read(4).order(order).float
        GgufValueType.BOOL -> raf.readUnsignedByte() != 0
        GgufValueType.STRING -> string()
        GgufValueType.ARRAY -> {
            val elementType = GgufValueType.fromId(u32().toInt())
            val count = u64().toLongExact("array length")
            GgufArrayValue(elementType, List(count.toIntExact("array length")) { value(elementType) })
        }
        GgufValueType.UINT64 -> u64()
        GgufValueType.INT64 -> read(8).order(order).long
        GgufValueType.FLOAT64 -> read(8).order(order).double
    }

    private fun read(size: Int): ByteBuffer {
        val bytes = ByteArray(size)
        raf.readFully(bytes)
        return ByteBuffer.wrap(bytes)
    }
}

private class HeaderWriter(littleEndian: Boolean) {
    private val order = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    private val out = ByteArrayOutputStream()

    fun bytes(bytes: ByteArray) {
        out.write(bytes)
    }

    fun u32(value: UInt) {
        bytes(ByteBuffer.allocate(4).order(order).putInt(value.toInt()).array())
    }

    fun u64(value: ULong) {
        bytes(ByteBuffer.allocate(8).order(order).putLong(value.toLong()).array())
    }

    fun string(value: String) {
        val encoded = value.toByteArray(StandardCharsets.UTF_8)
        u64(encoded.size.toULong())
        bytes(encoded)
    }

    fun value(entry: GgufMetadataEntry) {
        if (entry.type == GgufValueType.ARRAY) {
            val elementType = entry.arrayType ?: GgufValueType.STRING
            val values = entry.value as? List<*> ?: emptyList<Any?>()
            u32(elementType.id.toUInt())
            u64(values.size.toULong())
            values.forEach { scalar(elementType, it) }
        } else {
            scalar(entry.type, entry.value)
        }
    }

    fun padTo(alignment: Long) {
        val remainder = out.size().toLong() % alignment
        if (remainder == 0L) return
        repeat((alignment - remainder).toInt()) { out.write(0) }
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun scalar(type: GgufValueType, value: Any?) {
        when (type) {
            GgufValueType.UINT8, GgufValueType.INT8, GgufValueType.BOOL -> out.write(
                when (value) {
                    is Boolean -> if (value) 1 else 0
                    is Number -> value.toInt()
                    is UByte -> value.toInt()
                    else -> 0
                }
            )
            GgufValueType.UINT16, GgufValueType.INT16 -> bytes(ByteBuffer.allocate(2).order(order).putShort(numberToLong(value).toShort()).array())
            GgufValueType.UINT32, GgufValueType.INT32 -> u32(numberToULong(value).toUInt())
            GgufValueType.FLOAT32 -> bytes(ByteBuffer.allocate(4).order(order).putFloat(numberToDouble(value).toFloat()).array())
            GgufValueType.STRING -> string(value?.toString() ?: "")
            GgufValueType.ARRAY -> error("Nested GGUF arrays are not supported.")
            GgufValueType.UINT64, GgufValueType.INT64 -> u64(numberToULong(value))
            GgufValueType.FLOAT64 -> bytes(ByteBuffer.allocate(8).order(order).putDouble(numberToDouble(value)).array())
        }
    }
}

fun Long.toIntExact(label: String): Int {
    require(this <= Int.MAX_VALUE) { "$label is too large: $this" }
    return toInt()
}

fun ULong.toLongExact(label: String): Long {
    require(this <= Long.MAX_VALUE.toULong()) { "$label is too large: $this" }
    return toLong()
}

private fun numberToULong(value: Any?): ULong = when (value) {
    is UByte -> value.toULong()
    is UShort -> value.toULong()
    is UInt -> value.toULong()
    is ULong -> value
    is Byte -> value.toLong().toULong()
    is Short -> value.toLong().toULong()
    is Int -> value.toLong().toULong()
    is Long -> value.toULong()
    is Number -> value.toLong().toULong()
    else -> 0u
}

private fun numberToLong(value: Any?): Long = when (value) {
    is UByte -> value.toLong()
    is UShort -> value.toLong()
    is UInt -> value.toLong()
    is ULong -> value.toLong()
    is Number -> value.toLong()
    else -> 0L
}

private fun numberToDouble(value: Any?): Double = when (value) {
    is UByte -> value.toDouble()
    is UShort -> value.toDouble()
    is UInt -> value.toDouble()
    is ULong -> value.toDouble()
    is Number -> value.toDouble()
    else -> 0.0
}
