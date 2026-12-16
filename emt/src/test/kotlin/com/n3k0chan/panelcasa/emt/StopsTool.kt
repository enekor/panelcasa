package com.n3k0chan.panelcasa.emt

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Regenera la lista de paradas empaquetada a partir del GTFS abierto de la EMT (ver docs/entorno.md).
 * Uso: ./gradlew :emt:stops -Pzip=/ruta/gtfs_emt.zip
 */
fun main(args: Array<String>) {
    val zip = File(args[0])
    val out = File(args[1])
    val lines = ZipFile(zip).use { z ->
        val entry = z.getEntry("stops.txt") ?: error("El zip no tiene stops.txt")
        z.getInputStream(entry).bufferedReader(Charsets.UTF_8).useLines { seq ->
            val it = seq.iterator()
            val header = splitCsv(it.next().removePrefix("﻿"))
            fun col(name: String) = header.indexOf(name).also { i -> require(i >= 0) { "Falta la columna $name" } }
            val code = header.indexOf("stop_code")
            val id = col("stop_id"); val name = col("stop_name"); val lat = col("stop_lat"); val lon = col("stop_lon")
            val type = header.indexOf("location_type")
            val result = ArrayList<String>()
            while (it.hasNext()) {
                val r = splitCsv(it.next())
                if (type >= 0 && r.getOrNull(type).orEmpty().let { t -> t.isNotEmpty() && t != "0" }) continue
                val num = (if (code >= 0) r[code] else "").ifEmpty { r[id] }.trim()
                if (num.isEmpty() || num.any { c -> !c.isDigit() }) continue
                val n = r[name].replace('|', '/').trim().replace(Regex("\\s+"), " ")
                result.add(String.format(Locale.ROOT, "%s|%s|%.5f|%.5f", num, n, r[lat].toDouble(), r[lon].toDouble()))
            }
            result
        }
    }
    out.parentFile.mkdirs()
    out.writeText(lines.distinctBy { it.substringBefore('|') }.sortedBy { it.substringBefore('|').toInt() }.joinToString("\n", postfix = "\n"))
    println("${lines.size} paradas → $out (${out.length()} bytes)")
}

/** CSV con comillas dobles (los nombres pueden llevar comas). */
internal fun splitCsv(line: String): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { sb.append('"'); i++ }
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> { out.add(sb.toString()); sb.setLength(0) }
            else -> sb.append(c)
        }
        i++
    }
    out.add(sb.toString())
    return out
}
