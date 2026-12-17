package com.clip.sync

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Lightweight, zero-dependency QR Code encoder (ISO/IEC 18004, Byte Mode, ECC Level L, Versions 1..20).
 * Supports up to 858 UTF-8 bytes — plenty for CLIPSYNC_PAIR bundles and URLs.
 */
object QrCodeGenerator {

    // Total codewords, ECC codewords per block, (group1Blocks, group1DataCw, group2Blocks, group2DataCw) for ECC Level L, Versions 1..20
    private data class VersionInfo(
        val version: Int,
        val ecPerBlock: Int,
        val g1Blocks: Int,
        val g1Data: Int,
        val g2Blocks: Int = 0,
        val g2Data: Int = 0
    ) {
        val totalDataCw: Int get() = g1Blocks * g1Data + g2Blocks * g2Data
        val size: Int get() = 17 + version * 4
    }

    private val VERSIONS_L = listOf(
        VersionInfo(1, 7, 1, 19),
        VersionInfo(2, 10, 1, 34),
        VersionInfo(3, 15, 1, 55),
        VersionInfo(4, 20, 1, 80),
        VersionInfo(5, 26, 1, 108),
        VersionInfo(6, 18, 2, 68),
        VersionInfo(7, 20, 2, 78),
        VersionInfo(8, 24, 2, 97),
        VersionInfo(9, 30, 2, 116),
        VersionInfo(10, 18, 2, 68, 2, 69),
        VersionInfo(11, 20, 4, 81),
        VersionInfo(12, 24, 2, 92, 2, 93),
        VersionInfo(13, 26, 4, 107),
        VersionInfo(14, 30, 3, 115, 1, 116),
        VersionInfo(15, 22, 5, 87, 1, 88),
        VersionInfo(16, 24, 5, 98, 1, 99),
        VersionInfo(17, 28, 1, 107, 5, 108),
        VersionInfo(18, 30, 5, 120, 1, 121),
        VersionInfo(19, 28, 3, 113, 4, 114),
        VersionInfo(20, 28, 3, 107, 5, 108)
    )

    private val ALIGNMENT_POS = arrayOf(
        intArrayOf(),
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50),
        intArrayOf(6, 30, 54),
        intArrayOf(6, 32, 58),
        intArrayOf(6, 34, 62),
        intArrayOf(6, 26, 46, 66),
        intArrayOf(6, 26, 48, 70),
        intArrayOf(6, 26, 50, 74),
        intArrayOf(6, 30, 54, 78),
        intArrayOf(6, 30, 56, 82),
        intArrayOf(6, 30, 58, 86),
        intArrayOf(6, 34, 62, 90)
    )

    // Precomputed GF(256) exp/log tables with primitive polynomial 0x11D
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val factor = gfExp[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun rsCompute(data: IntArray, ecLen: Int): IntArray {
        val gen = rsGenerator(ecLen)
        val res = IntArray(ecLen)
        for (b in data) {
            val factor = b xor res[0]
            System.arraycopy(res, 1, res, 0, ecLen - 1)
            res[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                res[j] = res[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return res
    }

    fun generateBitmap(content: String, sizePx: Int = 640): Bitmap? {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val vi = VERSIONS_L.firstOrNull { v ->
            val countBits = if (v.version <= 9) 8 else 16
            val neededBits = 4 + countBits + bytes.size * 8
            neededBits <= v.totalDataCw * 8
        } ?: return null

        // 1. Build bit stream: Byte Mode (0100) + length + payload + terminator + padding
        val bits = ArrayList<Boolean>(vi.totalDataCw * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add(((value ushr i) and 1) != 0)
        }
        pushBits(0b0100, 4)
        pushBits(bytes.size, if (vi.version <= 9) 8 else 16)
        for (b in bytes) pushBits(b.toInt() and 0xFF, 8)
        val capacityBits = vi.totalDataCw * 8
        val termLen = minOf(4, capacityBits - bits.size)
        pushBits(0, termLen)
        while (bits.size % 8 != 0) bits.add(false)
        val padBytes = intArrayOf(0xEC, 0x11)
        var padIdx = 0
        while (bits.size < capacityBits) {
            pushBits(padBytes[padIdx % 2], 8)
            padIdx++
        }

        // Convert to data codewords
        val dataCw = IntArray(vi.totalDataCw) { idx ->
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or if (bits[idx * 8 + b]) 1 else 0
            }
            v
        }

        // 2. Split into RS blocks & interleave
        val dataBlocks = ArrayList<IntArray>()
        val ecBlocks = ArrayList<IntArray>()
        var offset = 0
        repeat(vi.g1Blocks) {
            val block = dataCw.copyOfRange(offset, offset + vi.g1Data)
            offset += vi.g1Data
            dataBlocks.add(block)
            ecBlocks.add(rsCompute(block, vi.ecPerBlock))
        }
        repeat(vi.g2Blocks) {
            val block = dataCw.copyOfRange(offset, offset + vi.g2Data)
            offset += vi.g2Data
            dataBlocks.add(block)
            ecBlocks.add(rsCompute(block, vi.ecPerBlock))
        }

        val maxDataLen = maxOf(vi.g1Data, vi.g2Data)
        val finalCw = ArrayList<Int>()
        for (i in 0 until maxDataLen) {
            for (blk in dataBlocks) if (i < blk.size) finalCw.add(blk[i])
        }
        for (i in 0 until vi.ecPerBlock) {
            for (ec in ecBlocks) finalCw.add(ec[i])
        }

        // 3. Draw function patterns
        val n = vi.size
        val isFunc = Array(n) { BooleanArray(n) }
        val modules = Array(n) { BooleanArray(n) }

        fun setFunc(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until n && c in 0 until n) {
                isFunc[r][c] = true
                modules[r][c] = dark
            }
        }

        fun drawFinder(tr: Int, tc: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = tr + dr
                    val c = tc + dc
                    if (r !in 0 until n || c !in 0 until n) continue
                    val dark = dr in 0..6 && dc in 0..6 &&
                        (dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4))
                    setFunc(r, c, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, n - 7)
        drawFinder(n - 7, 0)

        // Timing patterns
        for (i in 8 until n - 8) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }

        // Alignment patterns
        val align = ALIGNMENT_POS[vi.version]
        for (r in align) {
            for (c in align) {
                if ((r == 6 && c == 6) || (r == 6 && c == n - 7) || (r == n - 7 && c == 6)) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                        setFunc(r + dr, c + dc, dist != 1)
                    }
                }
            }
        }

        // Reserve format info + dark module
        for (i in 0..8) {
            if (i != 6) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
        }
        for (i in 0..7) {
            setFunc(8, n - 1 - i, false)
            setFunc(n - 1 - i, 8, false)
        }
        setFunc(n - 8, 8, true)

        // Version info (versions >= 7)
        if (vi.version >= 7) {
            var rem = vi.version
            repeat(12) {
                rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
            }
            val verBits = (vi.version shl 12) or rem
            for (i in 0 until 18) {
                val bit = ((verBits ushr i) and 1) != 0
                val a = n - 11 + (i % 3)
                val b = i / 3
                setFunc(a, b, bit)
                setFunc(b, a, bit)
            }
        }

        // 4. Place data bits in zigzag order with mask 0 ((r + c) % 2 == 0)
        // Using mask 0 (or selecting best of 0..3 for clean scannability)
        val rawModules = Array(n) { r -> modules[r].copyOf() }
        var bitIdx = 0
        val totalBits = finalCw.size * 8
        var col = n - 1
        var upward = true
        while (col >= 1) {
            if (col == 6) col--
            for (step in 0 until n) {
                val row = if (upward) n - 1 - step else step
                for (dx in 0..1) {
                    val c = col - dx
                    if (!isFunc[row][c]) {
                        val dark = if (bitIdx < totalBits) {
                            val cw = finalCw[bitIdx / 8]
                            ((cw ushr (7 - (bitIdx % 8))) and 1) != 0
                        } else false
                        rawModules[row][c] = dark
                        bitIdx++
                    }
                }
            }
            upward = !upward
            col -= 2
        }

        // Evaluate masks 0..7 and pick lowest penalty score
        var bestMask = 0
        var bestScore = Int.MAX_VALUE
        var bestGrid = rawModules

        for (mask in 0..7) {
            val grid = Array(n) { r ->
                BooleanArray(n) { c ->
                    val invert = !isFunc[r][c] && when (mask) {
                        0 -> (r + c) % 2 == 0
                        1 -> r % 2 == 0
                        2 -> c % 3 == 0
                        3 -> (r + c) % 3 == 0
                        4 -> (r / 2 + c / 3) % 2 == 0
                        5 -> (r * c) % 2 + (r * c) % 3 == 0
                        6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
                        else -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
                    }
                    rawModules[r][c] xor invert
                }
            }
            writeFormatBits(grid, n, mask)
            val score = penaltyScore(grid, n)
            if (score < bestScore) {
                bestScore = score
                bestMask = mask
                bestGrid = grid
            }
        }
        writeFormatBits(bestGrid, n, bestMask)

        // 5. Render crisp Bitmap with 4-module quiet zone
        val quiet = 4
        val totalModules = n + quiet * 2
        val scale = maxOf(2, sizePx / totalModules)
        val bmpSize = totalModules * scale
        val pixels = IntArray(bmpSize * bmpSize) { Color.WHITE }
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (bestGrid[r][c]) {
                    val y0 = (r + quiet) * scale
                    val x0 = (c + quiet) * scale
                    for (dy in 0 until scale) {
                        val rowOff = (y0 + dy) * bmpSize + x0
                        for (dx in 0 until scale) {
                            pixels[rowOff + dx] = Color.BLACK
                        }
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, bmpSize, bmpSize, Bitmap.Config.ARGB_8888)
    }

    private fun writeFormatBits(grid: Array<BooleanArray>, n: Int, mask: Int) {
        // ECC Level L = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        // Around top-left finder
        for (i in 0..5) grid[8][i] = ((bits ushr (14 - i)) and 1) != 0
        grid[8][7] = ((bits ushr 8) and 1) != 0
        grid[8][8] = ((bits ushr 7) and 1) != 0
        grid[7][8] = ((bits ushr 6) and 1) != 0
        for (i in 0..5) grid[5 - i][8] = ((bits ushr (5 - i)) and 1) != 0

        // Bottom-left & top-right
        for (i in 0..6) grid[n - 1 - i][8] = ((bits ushr (14 - i)) and 1) != 0
        for (i in 0..7) grid[8][n - 8 + i] = ((bits ushr (7 - i)) and 1) != 0
    }

    private fun penaltyScore(grid: Array<BooleanArray>, n: Int): Int {
        var score = 0
        for (r in 0 until n) {
            var run = 1
            for (c in 1 until n) {
                if (grid[r][c] == grid[r][c - 1]) {
                    run++
                    if (run == 5) score += 3 else if (run > 5) score += 1
                } else run = 1
            }
        }
        for (c in 0 until n) {
            var run = 1
            for (r in 1 until n) {
                if (grid[r][c] == grid[r - 1][c]) {
                    run++
                    if (run == 5) score += 3 else if (run > 5) score += 1
                } else run = 1
            }
        }
        for (r in 0 until n - 1) {
            for (c in 0 until n - 1) {
                val v = grid[r][c]
                if (v == grid[r][c + 1] && v == grid[r + 1][c] && v == grid[r + 1][c + 1]) {
                    score += 3
                }
            }
        }
        return score
    }
}
