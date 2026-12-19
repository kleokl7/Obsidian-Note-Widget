package com.kleanthi.obsidianwidget.core.tasks

import com.kleanthi.obsidianwidget.core.MarkdownParser
import com.kleanthi.obsidianwidget.core.BlockType
import com.kleanthi.obsidianwidget.core.QueryRows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Runs only with VAULT_DIR set: parses every note in a real vault and runs every ```tasks block. */
class RealVaultSmokeTest {
    @Test fun parsesWholeVault() {
        val dir = System.getenv("VAULT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val t0 = System.nanoTime()
        val files = dir!!.walkTopDown().onEnter { !it.name.startsWith(".") }
            .filter { it.isFile && it.name.endsWith(".md") }.toList()
        val tasks = mutableListOf<VaultTask>()
        var slowest = 0L to ""
        for (f in files) {
            val rel = f.relativeTo(dir).invariantSeparatorsPath
            val s = System.nanoTime()
            tasks += TaskLineParser.parseFile(rel, f.readText())
            val d = System.nanoTime() - s
            if (d > slowest.first) slowest = d to rel
        }
        println("notes=${files.size} tasks=${tasks.size} parseMs=${(System.nanoTime() - t0) / 1_000_000} slowest=${slowest.first / 1_000_000}ms ${slowest.second}")
        val today = LocalDate.now()
        for (f in files) {
            val text = f.readText()
            if (!text.contains("```tasks")) continue
            val rel = f.relativeTo(dir).invariantSeparatorsPath
            for (b in MarkdownParser.parse(text).filter { it.type == BlockType.QUERY }) {
                val s = System.nanoTime()
                val q = QueryParser.parse(b.text, rel)
                val r = QueryEngine.run(q, tasks, today)
                val rows = QueryRows.build(r, q.hideOptions, today)
                println("query in $rel: ${rows.size} rows, ${(System.nanoTime() - s) / 1_000_000}ms, warnings=${q.warnings + r.warnings}")
            }
        }
    }
}
