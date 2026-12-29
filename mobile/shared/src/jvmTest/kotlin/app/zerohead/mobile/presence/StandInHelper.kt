package app.zerohead.mobile.presence

import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.readLines
import kotlin.io.path.writeLines
import kotlin.io.path.writeText
import kotlin.system.exitProcess

/**
 * Stands in for `zerohead-presence`: writes each line it gets to `heard` in the folder it is given, and says
 * the next line of `script`. `HANG` says nothing for ever, `DIE` ends it.
 */
fun main(args: Array<String>) {
    val folder = Path.of(args.single())
    while (true) {
        val line = readlnOrNull() ?: return
        folder.resolve("heard").writeText("$line\n", options = arrayOf(StandardOpenOption.CREATE, StandardOpenOption.APPEND))
        val script = folder.resolve("script")
        val lines = script.readLines()
        script.writeLines(lines.drop(1))
        when (val say = lines.firstOrNull()) {
            null, "DIE" -> exitProcess(1)
            "HANG" -> Thread.sleep(Long.MAX_VALUE)
            else -> println(say)
        }
    }
}
