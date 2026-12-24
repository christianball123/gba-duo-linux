package com.khumam.gbaduo.linux

import java.io.File
import kotlin.system.exitProcess

/** Command line: `gbaduo [--windowed] [--size WxH] [--launch <rom>] [<rom>]`. */
class Args(val windowed: Boolean, val width: Int, val height: Int, val launch: File?)

fun parseArgs(argv: Array<String>): Args {
    var windowed = System.getenv("GBADUO_WINDOWED") == "1"
    var w = 1280
    var h = 720
    var launch: File? = null
    var i = 0
    while (i < argv.size) {
        when (val a = argv[i]) {
            "--windowed" -> windowed = true
            "--size" -> { argv.getOrNull(++i)?.split('x')?.let { w = it[0].toInt(); h = it[1].toInt() } }
            "--launch" -> launch = argv.getOrNull(++i)?.let(::File)
            "--help", "-h" -> {
                println("GBADuo for Linux ${com.khumam.gbaduo.BuildConfig.VERSION_NAME}\n\nUsage: gbaduo [--windowed] [--size WxH] [--launch <rom>]")
                exitProcess(0)
            }
            else -> if (!a.startsWith("-")) launch = File(a)
        }
        i++
    }
    return Args(windowed, w, h, launch)
}

fun main(argv: Array<String>) {
    System.setProperty("skiko.renderApi", "SOFTWARE")
    val args = parseArgs(argv)
    Updater.argv = argv
    // Upstream's start-up (GbaDuoApp): the chosen language for its screens and for companion pack texts.
    com.khumam.gbaduo.i18n.Language.apply(App.context)
    com.khumam.gbaduo.i18n.PackText.configure(App.context)
    App.start(args) {
        val rom = args.launch
        if (rom != null) {
            // Started for one game (a Steam shortcut): leaving the game leaves the app.
            PlayerScreen.open(rom) { App.quit() } ?: LibraryScreen()
        } else LibraryScreen()
    }
    PlayerScreen.awaitSaves()
    exitProcess(0)
}
