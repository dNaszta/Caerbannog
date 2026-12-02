package dev.caerbannog.core.access

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

/** M10-06: what a block wrote to standard output, standard error and the `java.util.logging` root logger. A test that hostile values are in no log asks this (no sleeps, no files). */
internal object LogCapture {
    suspend fun run(block: suspend () -> Unit): Pair<String, List<String>> {
        val oldOut = System.out
        val oldErr = System.err
        val bytes = ByteArrayOutputStream()
        val records = mutableListOf<String>()
        val root = Logger.getLogger("")
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                records += listOfNotNull(record.message, record.parameters?.joinToString(" "), record.thrown?.toString()).joinToString(" ")
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        System.setOut(PrintStream(bytes, true))
        System.setErr(PrintStream(bytes, true))
        root.addHandler(handler)
        try {
            block()
        } finally {
            root.removeHandler(handler)
            System.setOut(oldOut)
            System.setErr(oldErr)
        }
        return bytes.toString() to records
    }
}
