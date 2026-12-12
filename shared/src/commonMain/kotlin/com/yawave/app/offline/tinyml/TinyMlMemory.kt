package com.yawave.app.offline.tinyml

internal class TinyMlSource(private val words: IntArray, val offset: Int) {
    val size get() = words.size
    fun read(index: Int): Int {
        checkRange(index, 1)
        return words[index]
    }
    fun checkRange(start: Int, count: Int) = checkTinyMlRange(start, count.toLong(), size)
    fun strided(stride: Int, count: Int) {
        if (stride < 0 || count < 0) fault("Negative TinyML vector stride or length")
        checkTinyMlRange(offset, count.toLong() * stride, size)
    }
}

internal fun checkTinyMlRange(start: Int, count: Long, size: Int) {
    if (start < 0 || count < 0 || start.toLong() + count > size) fault("TinyML memory range exceeds $size words")
}

/** ROM reads select a single immutable space; block reads cannot straddle RAM/ROM. */
internal class TinyMlMemory(
    private val ram: IntArray,
    private val rom: IntArray,
    private val consumeWork: (Long) -> Unit = {},
) {
    val ramSize get() = ram.size
    val romSize get() = rom.size
    fun readRam(address: Int): Int {
        checkRamRange(address, 1)
        return ram[address]
    }
    fun readRom(index: Int): Int {
        checkTinyMlRange(index, 1, rom.size)
        return rom[index]
    }
    fun read(address: Int): Int = if (address < ram.size) readRam(address) else readRom(address - ram.size)
    fun write(address: Int, value: Int) {
        checkRamRange(address, 1)
        ram[address] = value
    }
    fun checkRamRange(start: Int, count: Int) = checkTinyMlRange(start, count.toLong(), ram.size)
    fun stridedRam(start: Int, stride: Int, count: Int) {
        if (stride < 0 || count < 0) fault("Negative TinyML vector stride or length")
        checkTinyMlRange(start, count.toLong() * stride, ram.size)
    }
    fun source(base: Int): TinyMlSource {
        if (base < 0) fault("Negative TinyML address")
        return if (base < ram.size) TinyMlSource(ram, base) else TinyMlSource(rom, base - ram.size)
    }
    fun copy(source: Int, destination: Int, count: Int) {
        val input = this.source(source)
        input.checkRange(input.offset, count)
        checkRamRange(destination, count)
        val saved = IntArray(count) { input.read(input.offset + it) }
        saved.copyInto(ram, destination)
    }
    fun readString(address: Int): String {
        val input = source(address)
        val bytes = ArrayList<Byte>()
        for (index in 0..8192) {
            consumeWork(1)
            val word = input.read(input.offset + index)
            if (word == 0) return bytes.toByteArray().decodeToString().replace("%s", "%@")
            bytes.add(word.toByte())
        }
        fault("Unterminated TinyML string")
    }
    fun snapshot(): IntArray = ram.copyOf()
}
