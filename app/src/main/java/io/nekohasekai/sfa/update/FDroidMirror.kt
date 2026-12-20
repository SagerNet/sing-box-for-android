package io.nekohasekai.sfa.update

import io.nekohasekai.libbox.Libbox

data class FDroidMirror(
    val url: String,
    val name: String,
    val country: String = "",
) {
    companion object {
        val builtin by lazy {
            buildList {
                val mirrors = Libbox.getFDroidMirrors()
                while (mirrors.hasNext()) {
                    val mirror = mirrors.next()
                    add(FDroidMirror(mirror.url, mirror.name, mirror.country))
                }
            }
        }

        val default by lazy { builtin.first { it.url == "https://f-droid.org/repo" } }

        fun fromCustom(entry: String) = FDroidMirror(entry.substringAfter('|'), entry.substringBefore('|'))
    }
}
