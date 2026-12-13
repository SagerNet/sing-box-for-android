package io.nekohasekai.sfa.update

import io.nekohasekai.libbox.getFDroidMirrors

data class FDroidMirror(
    val url: String,
    val name: String,
    val country: String = "",
) {
    companion object {
        val builtin by lazy {
            getFDroidMirrors().map { mirror ->
                FDroidMirror(mirror.url, mirror.name, mirror.country)
            }
        }

        val default by lazy { builtin.first { it.url == "https://f-droid.org/repo" } }

        fun fromCustom(entry: String) = FDroidMirror(entry.substringAfter('|'), entry.substringBefore('|'))
    }
}
