// GBADuo for Linux: upstream GBADuo's own Kotlin (compiled from the pinned checkout in work/upstream, minus the files listed in
// upstream-replaced.txt) plus this port's Linux side in src/main/kotlin: small stand-ins for the Android APIs upstream's code uses
// (android/), and the screens (SDL3 windows through LWJGL, drawn with Compose).
plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    application
}

val upstream = rootProject.file(providers.gradleProperty("upstreamDir").getOrElse("work/upstream"))
val upstreamJava = File(upstream, "app/src/main/java")
val replaced = file("upstream-replaced.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

// linux-arm64 for the Thor, linux-x64 for tests and screenshots on a PC.
val target = providers.gradleProperty("target").getOrElse(
    if (System.getProperty("os.arch") in listOf("aarch64", "arm64")) "linux-arm64" else "linux-x64")
val lwjglNatives = if (target == "linux-arm64") "natives-linux-arm64" else "natives-linux"
val composeVersion = "1.5.12"
val lwjglVersion = "3.4.3"

kotlin {
    jvmToolchain(21)
    sourceSets["main"].kotlin.srcDir(upstreamJava)
}
sourceSets["main"].resources.srcDir(File(upstream, "app/src/main/assets"))
sourceSets["main"].resources.srcDir(File(upstream, "app/src/main/res/font"))

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    val prefix = upstreamJava.absolutePath + "/com/khumam/gbaduo/"
    exclude { el -> el.file.absolutePath.startsWith(prefix) && el.file.absolutePath.removePrefix(prefix) in replaced }
    compilerOptions.freeCompilerArgs.addAll("-nowarn", "-Xsuppress-version-warnings", "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi", "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi", "-opt-in=androidx.compose.ui.text.ExperimentalTextApi")
}

dependencies {
    implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
    implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
    implementation("org.jetbrains.compose.ui:ui-desktop:$composeVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.json:json:20231013")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
    implementation(platform("org.lwjgl:lwjgl-bom:$lwjglVersion"))
    for (m in listOf("lwjgl", "lwjgl-sdl", "lwjgl-opengles", "lwjgl-egl")) {
        implementation("org.lwjgl:$m")
        if (m != "lwjgl-egl") runtimeOnly("org.lwjgl:$m::$lwjglNatives")
    }
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

// Skia for Compose: the runtime for the machine the app is built for.
configurations.all {
    resolutionStrategy.dependencySubstitution { }
}
dependencies {
    val skiko = "0.7.85.4"
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-$target:$skiko")
}

application {
    mainClass.set("com.khumam.gbaduo.linux.MainKt")
    applicationDefaultJvmArgs = listOf("-Djava.library.path=" + rootProject.file("build/native").absolutePath)
}

// Upstream's R (string, plural and other resource ids, from res/ and from what its code names) and BuildConfig, as Kotlin.
val generateResources by tasks.registering {
    val res = File(upstream, "app/src/main/res")
    val out = layout.buildDirectory.dir("generated/res/kotlin")
    inputs.dir(res)
    inputs.dir(upstreamJava)
    outputs.dir(out)
    doLast {
        fun unescape(s: String): String {
            val t = s.trim().let { if (it.length >= 2 && it.startsWith("\"") && it.endsWith("\"")) it.substring(1, it.length - 1) else it }
            val b = StringBuilder()
            var i = 0
            while (i < t.length) {
                val c = t[i]
                if (c == '\\' && i + 1 < t.length) {
                    val n = t[i + 1]
                    when (n) {
                        'n' -> { b.append('\n'); i += 2 }
                        't' -> { b.append('\t'); i += 2 }
                        'u' -> { b.append(t.substring(i + 2, i + 6).toInt(16).toChar()); i += 6 }
                        else -> { b.append(n); i += 2 }
                    }
                } else { b.append(c); i++ }
            }
            return b.toString()
        }
        fun lit(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t").replace("$", "\\$") + "\""
        /** A strings.xml: its strings and plurals ("@string/x" references are resolved by the caller). */
        fun parse(file: File): Pair<LinkedHashMap<String, String>, LinkedHashMap<String, Map<String, String>>> {
            val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val strings = LinkedHashMap<String, String>()
            val plurals = LinkedHashMap<String, Map<String, String>>()
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val n = nodes.item(i) as? org.w3c.dom.Element ?: continue
                when (n.tagName) {
                    "string" -> strings[n.getAttribute("name")] = unescape(n.textContent)
                    "plurals" -> {
                        val items = n.getElementsByTagName("item")
                        plurals[n.getAttribute("name")] = (0 until items.length).associate { j ->
                            val e = items.item(j) as org.w3c.dom.Element
                            e.getAttribute("quantity") to unescape(e.textContent)
                        }
                    }
                }
            }
            return strings to plurals
        }
        val (strings, plurals) = parse(File(res, "values/strings.xml"))
        for ((k, v) in strings.toMap()) if (v.startsWith("@string/")) strings[k] = strings[v.removePrefix("@string/")] ?: v
        // Translations: values-<language>/strings.xml (values-es, values-pt-rBR, ...), looked up before the default.
        val locales = res.listFiles()!!.filter { it.isDirectory && Regex("""values-[a-z]{2,3}(-r[A-Z]{2})?""").matches(it.name) && File(it, "strings.xml").isFile }
            .sortedBy { it.name }.associate { dir ->
                val code = dir.name.removePrefix("values-").replace("-r", "-")
                val (ls, lp) = parse(File(dir, "strings.xml"))
                for ((k, v) in ls.toMap()) if (v.startsWith("@string/")) ls[k] = ls[v.removePrefix("@string/")] ?: strings[v.removePrefix("@string/")] ?: v
                code to (ls.filterKeys { it in strings } to lp.filterKeys { it in plurals })
            }
        val used = HashMap<String, MutableSet<String>>()
        upstreamJava.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            Regex("""\bR\.(\w+)\.(\w+)""").findAll(f.readText()).forEach { used.getOrPut(it.groupValues[1]) { sortedSetOf() } += it.groupValues[2] }
        }
        res.listFiles()!!.filter { it.isDirectory && !it.name.startsWith("values") }.forEach { dir ->
            val type = dir.name.substringBefore('-')
            dir.listFiles()!!.forEach { used.getOrPut(type) { sortedSetOf() } += it.nameWithoutExtension }
        }
        used.getOrPut("string") { sortedSetOf() } += strings.keys
        used.getOrPut("plurals") { sortedSetOf() } += plurals.keys
        var next = 0x7f000001
        val ids = HashMap<String, Int>()
        val sb = StringBuilder("package com.khumam.gbaduo\n\n// Generated from upstream's res/ (app/build.gradle.kts).\n@Suppress(\"ClassName\", \"unused\")\nobject R {\n")
        for ((type, names) in used.toSortedMap()) {
            sb.append("    object $type {\n")
            for (name in names) { val id = next++; ids["$type/$name"] = id; sb.append("        const val $name = $id\n") }
            sb.append("    }\n")
        }
        sb.append("    @JvmField val stringTable: Map<Int, String> = hashMapOf(\n")
        for ((k, v) in strings) sb.append("        ${ids["string/$k"]} to ${lit(v)},\n")
        sb.append("    )\n    @JvmField val pluralTable: Map<Int, Map<String, String>> = hashMapOf(\n")
        for ((k, v) in plurals) sb.append("        ${ids["plurals/$k"]} to mapOf(${v.entries.joinToString { "${lit(it.key)} to ${lit(it.value)}" }}),\n")
        sb.append("    )\n")
        // One object per language, so no class initialiser grows past the JVM's 64 KB method limit.
        sb.append("    @JvmField val localeNames: List<String> = listOf(${locales.keys.joinToString { lit(it) }})\n")
        sb.append("    fun localeStrings(code: String): Map<Int, String>? = when (code) {\n")
        for (code in locales.keys) sb.append("        ${lit(code)} -> Locale_${code.replace('-', '_')}.strings\n")
        sb.append("        else -> null\n    }\n")
        sb.append("    fun localePlurals(code: String): Map<Int, Map<String, String>>? = when (code) {\n")
        for (code in locales.keys) sb.append("        ${lit(code)} -> Locale_${code.replace('-', '_')}.plurals\n")
        sb.append("        else -> null\n    }\n}\n")
        for ((code, tables) in locales) {
            sb.append("\n@Suppress(\"ClassName\")\ninternal object Locale_${code.replace('-', '_')} {\n    val strings: Map<Int, String> = hashMapOf(\n")
            for ((k, v) in tables.first) sb.append("        ${ids["string/$k"]} to ${lit(v)},\n")
            sb.append("    )\n    val plurals: Map<Int, Map<String, String>> = hashMapOf(\n")
            for ((k, v) in tables.second) sb.append("        ${ids["plurals/$k"]} to mapOf(${v.entries.joinToString { "${lit(it.key)} to ${lit(it.value)}" }}),\n")
            sb.append("    )\n}\n")
        }
        val dir = out.get().asFile.resolve("com/khumam/gbaduo").apply { mkdirs() }
        dir.resolve("R.kt").writeText(sb.toString())
        val version = Regex("""versionName = "([^"]+)"""").find(File(upstream, "app/build.gradle.kts").readText())?.groupValues?.get(1) ?: "0"
        val code = Regex("""versionCode = (\d+)""").find(File(upstream, "app/build.gradle.kts").readText())?.groupValues?.get(1) ?: "0"
        // Upstream's own buildConfigField flags too (the first value given for each), so a new one needs no change here.
        val types = mapOf("boolean" to "Boolean", "int" to "Int", "long" to "Long", "String" to "String", "float" to "Float")
        val fields = LinkedHashMap<String, String>()
        Regex("""buildConfigField\(\s*"(\w+)"\s*,\s*"(\w+)"\s*,\s*"((?:[^"\\]|\\.)*)"\s*\)""").findAll(File(upstream, "app/build.gradle.kts").readText()).forEach { m ->
            val (type, name, value) = m.destructured
            val kt = types[type] ?: return@forEach
            fields.putIfAbsent(name, "    const val $name: $kt = ${value.replace("\\\"", "\"")}\n")
        }
        dir.resolve("BuildConfig.kt").writeText(
            "package com.khumam.gbaduo\n\nobject BuildConfig {\n    const val VERSION_NAME = \"$version\"\n    const val VERSION_CODE = $code\n" +
                "    const val APPLICATION_ID = \"com.khumam.gbaduo\"\n    const val DEBUG = false\n    const val BUILD_TYPE = \"release\"\n" +
                fields.values.joinToString("") + "}\n")
    }
}
kotlin.sourceSets["main"].kotlin.srcDir(generateResources)
