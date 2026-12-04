package com.sambasync.tool.core.samba

import com.sambasync.tool.data.model.SambaUser
import java.net.URI
import java.util.Locale

/** jcifs uses literal URL paths. Reject ambiguous characters before handing any name to it. */
class SmbEndpoint private constructor(private val authority: String, val root: List<String>) {
    val rootUrl = "smb://$authority/" + root.joinToString("/") + "/"

    fun resolve(value: String, directory: Boolean = value.endsWith('/')): String {
        val segments = if (value.startsWith("smb://", ignoreCase = true)) {
            val rest = value.substring(6)
            val target = rest.substringBefore('/')
            if (authorityOf(target) != authority) denied()
            split(rest.substringAfter('/', ""))
        } else {
            // Legacy task roots are share-relative to the server, e.g. /photos/family.
            if (value.startsWith("//")) denied()
            split(value)
        }
        if (segments.size < root.size || !root.indices.all { root[it] == segments[it] }) denied()
        return "smb://$authority/" + segments.joinToString("/") + if (directory) "/" else ""
    }

    fun belowRoot(url: String): Boolean = resolve(url).trimEnd('/') != rootUrl.trimEnd('/')

    companion object {
        private val deviceName = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?")
        fun from(user: SambaUser): SmbEndpoint = of(user.serverAddress, user.serverPort, user.defaultSharePath)
        fun of(host: String, port: Int, sharePath: String?): SmbEndpoint {
            if (port !in 1..65535 || host.isBlank() || host != host.trim() ||
                host.any { it in "/\\@#?%" || it.isWhitespace() }) denied()
            val ipHost = if (':' in host && !host.startsWith('[')) "[$host]" else host
            val authority = authorityOf("$ipHost:$port")
            val root = split(sharePath.orEmpty())
            if (root.isEmpty()) throw SecurityException("请先在连接设置中指定共享目录")
            return SmbEndpoint(authority, root)
        }
        private fun authorityOf(value: String): String {
            val uri = try { URI("smb://$value") } catch (_: Exception) { denied() }
            val host = uri.host?.lowercase(Locale.ROOT) ?: denied()
            val port = if (uri.port == -1) 445 else uri.port
            if (uri.rawUserInfo != null || uri.rawPath.isNotEmpty() || uri.rawQuery != null ||
                uri.rawFragment != null || port !in 1..65535 || value.endsWith(':')) denied()
            return "$host:$port"
        }

        private fun split(path: String): List<String> {
            if ("//" in path) denied()
            val trimmed = path.trim('/')
            return if (trimmed.isEmpty()) emptyList() else trimmed.split('/').map(::validateName)
        }

        fun validateName(name: String): String {
            if (name.isBlank() || name.length > 255 || name in setOf(".", "..") || name.last() in ". " ||
                name.any { it.isISOControl() || it in "\\/:*?\"<>|#%" } || deviceName.matches(name)) denied()
            return name
        }

        fun child(parentUrl: String, name: String, directory: Boolean = false): String =
            parentUrl.trimEnd('/') + "/" + validateName(name) + if (directory) "/" else ""

        private fun denied(): Nothing = throw SecurityException("路径无效，或超出已绑定的共享目录")
    }
}
