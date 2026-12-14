package com.kubernetes.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.kubernetes.model.AuthType
import com.kubernetes.model.CommandResult
import com.kubernetes.model.SshProfile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class OpenedExecChannel(
    val channel: ChannelExec,
    val output: InputStream,
    val error: InputStream
)

data class OpenedInteractiveChannel(
    val channel: ChannelExec,
    val input: OutputStream,
    val output: InputStream
)

/**
 * Thread-safe SSH Session Pool and multiplexer that caches and reuses active SSH connections per profile,
 * eliminating the expensive TCP and cryptographic authentication handshake on every command.
 */
object SshSessionPool {

    internal data class PoolKey(
        val host: String,
        val port: Int,
        val username: String,
        val authType: AuthType,
        val keyPath: String,
        val passwordFingerprint: String,
        val passphraseFingerprint: String
    )

    private class PooledSession(
        val session: Session,
        var lastUsedTime: Long = System.currentTimeMillis()
    ) {
        val lock = ReentrantLock()
    }

    private val pool = ConcurrentHashMap<PoolKey, PooledSession>()
    private val globalLock = ReentrantLock()

    internal fun getPoolKey(profile: SshProfile): PoolKey {
        return PoolKey(
            host = profile.host.trim().lowercase(),
            port = if (profile.port > 0) profile.port else 22,
            username = profile.username.trim(),
            authType = profile.authType,
            keyPath = profile.privateKeyPath.trim(),
            passwordFingerprint = fingerprint(profile.password),
            passphraseFingerprint = fingerprint(profile.passphrase)
        )
    }

    private fun fingerprint(value: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun validateProfile(profile: SshProfile) {
        if (profile.host.isBlank()) {
            throw IllegalStateException("SSH Host is not configured. Please open Plugin Settings.")
        }
        if (profile.username.isBlank()) {
            throw IllegalStateException("SSH Username is not configured. Please open Plugin Settings.")
        }
    }

    private fun getOrCreatePooledSession(profile: SshProfile, key: PoolKey): PooledSession {
        pool[key]?.takeIf { it.session.isConnected }?.let { return it }

        return globalLock.withLock {
            pool[key]?.takeIf { it.session.isConnected }?.let { return@withLock it }

            pool.remove(key)?.let { stale ->
                try {
                    stale.session.disconnect()
                } catch (_: Exception) {}
            }

            val session = createNewSession(profile)
            try {
                session.connect(profile.connectionTimeoutSeconds * 1000)
            } catch (e: Exception) {
                session.disconnect()
                if (e is JSchException && e.message?.startsWith("Auth fail") == true) {
                    throw IllegalStateException(describeAuthFailure(profile, e), e)
                }
                throw e
            }
            PooledSession(session).also { pool[key] = it }
        }
    }

    /** Runs a group of operations against one connected, reusable session. */
    fun <T> withSession(profile: SshProfile, block: (Session) -> T): T {
        validateProfile(profile)
        val key = getPoolKey(profile)
        val pooled = getOrCreatePooledSession(profile, key)

        return pooled.lock.withLock {
            try {
                if (!pooled.session.isConnected) {
                    pooled.session.connect(profile.connectionTimeoutSeconds * 1000)
                }
                pooled.lastUsedTime = System.currentTimeMillis()
                block(pooled.session)
            } catch (e: Exception) {
                if (!pooled.session.isConnected) {
                    pool.remove(key, pooled)
                    pooled.session.disconnect()
                }
                throw e
            }
        }
    }

    /** Opens a streaming exec channel on the persistent session without owning its lifetime. */
    fun openExecChannel(profile: SshProfile, command: String): OpenedExecChannel {
        return withSession(profile) { session ->
            val channel = session.openChannel("exec") as ChannelExec
            channel.setCommand(command)
            val output = channel.inputStream
            val error = channel.errStream
            try {
                channel.connect(profile.connectionTimeoutSeconds * 1000)
                OpenedExecChannel(channel, output, error)
            } catch (e: Exception) {
                channel.disconnect()
                invalidateSession(profile, session)
                throw e
            }
        }
    }

    /** Opens a PTY-backed exec channel on the pooled session for interactive terminal use. */
    fun openInteractiveExecChannel(profile: SshProfile, command: String): OpenedInteractiveChannel {
        return withSession(profile) { session ->
            val channel = session.openChannel("exec") as ChannelExec
            channel.setCommand(command)
            channel.setPty(true)
            channel.setPtyType("xterm-256color", 80, 24, 0, 0)
            val output = channel.inputStream
            val input = channel.outputStream
            try {
                channel.connect(profile.connectionTimeoutSeconds * 1000)
                OpenedInteractiveChannel(channel, input, output)
            } catch (e: Exception) {
                channel.disconnect()
                throw e
            }
        }
    }

    /**
     * Executes a command using a cached/pooled session, automatically creating a session if needed,
     * or reconnecting if the cached session became disconnected.
     */
    fun execute(
        profile: SshProfile,
        command: String,
        inputBytes: ByteArray? = null
    ): CommandResult {
        return withSession(profile) { session ->
            try {
                runCommandOnSession(session, command, profile.connectionTimeoutSeconds, inputBytes)
            } catch (e: Exception) {
                invalidateSession(profile, session)
                throw e
            }
        }
    }

    fun runCommandOnSession(
        session: Session,
        command: String,
        timeoutSeconds: Int,
        inputBytes: ByteArray? = null
    ): CommandResult {
        val channel = session.openChannel("exec") as ChannelExec
        try {
            channel.setCommand(command)

            if (inputBytes != null) {
                channel.setInputStream(ByteArrayInputStream(inputBytes))
            }

            val stdoutStream = ByteArrayOutputStream()
            val stderrStream = ByteArrayOutputStream()

            val inputStream = channel.inputStream
            val errStream = channel.errStream

            channel.connect(timeoutSeconds * 1000)

            val buffer = ByteArray(8192)
            val maxWaitMillis = (timeoutSeconds * 1000).toLong().coerceAtLeast(15000L)
            val startTime = System.currentTimeMillis()

            while (true) {
                while (inputStream.available() > 0) {
                    val len = inputStream.read(buffer, 0, buffer.size)
                    if (len < 0) break
                    stdoutStream.write(buffer, 0, len)
                }
                while (errStream.available() > 0) {
                    val len = errStream.read(buffer, 0, buffer.size)
                    if (len < 0) break
                    stderrStream.write(buffer, 0, len)
                }
                if (channel.isClosed) {
                    if (inputStream.available() > 0 || errStream.available() > 0) continue
                    break
                }
                if (System.currentTimeMillis() - startTime > maxWaitMillis) {
                    break
                }
                try {
                    Thread.sleep(20)
                } catch (_: InterruptedException) {
                    break
                }
            }

            val exitStatus = channel.exitStatus
            val output = stdoutStream.toString(Charsets.UTF_8.name())
            val error = stderrStream.toString(Charsets.UTF_8.name())

            return CommandResult(exitStatus, output, error)
        } finally {
            channel.disconnect()
        }
    }

    fun createNewSession(settings: SshProfile): Session {
        val jsch = JSch()

        if (settings.authType == AuthType.PRIVATE_KEY && settings.privateKeyPath.isNotBlank()) {
            val keyFile = File(resolveKeyPath(settings.privateKeyPath))
            if (!keyFile.exists()) {
                throw IllegalArgumentException("Private key file does not exist: ${keyFile.path}")
            }
            if (settings.passphrase.isNotEmpty()) {
                jsch.addIdentity(keyFile.absolutePath, settings.passphrase)
            } else {
                jsch.addIdentity(keyFile.absolutePath)
            }
        }

        val port = if (settings.port > 0) settings.port else 22
        val session = jsch.getSession(settings.username.trim(), settings.host.trim(), port)

        if (settings.password.isNotEmpty()) {
            session.setPassword(settings.password)
        }

        val config = Properties()
        config["StrictHostKeyChecking"] = "no"
        config["PreferredAuthentications"] = if (settings.authType == AuthType.PASSWORD) {
            "password,keyboard-interactive,publickey"
        } else {
            "publickey,keyboard-interactive,password"
        }
        session.setConfig(config)
        session.setServerAliveInterval(15_000)
        session.timeout = settings.connectionTimeoutSeconds * 1000

        return session
    }

    internal fun resolveKeyPath(path: String): String {
        val unquotedPath = path.trim().removeSurrounding("\"").removeSurrounding("'")
        val home = System.getProperty("user.home")
        return when {
            unquotedPath == "~" -> home
            unquotedPath.startsWith("~/") || unquotedPath.startsWith("~\\") ->
                File(home, unquotedPath.substring(2)).path
            else -> unquotedPath
        }
    }

    internal fun describeAuthFailure(profile: SshProfile, cause: JSchException): String {
        val port = if (profile.port > 0) profile.port else 22
        val reason = cause.message?.takeIf { it.isNotBlank() } ?: "Auth fail"
        val endpoint = "${profile.username.trim()}@${profile.host.trim()}:$port"
        return if (profile.authType == AuthType.PRIVATE_KEY) {
            "SSH authentication failed for $endpoint using private key '${profile.privateKeyPath.trim()}': $reason. " +
                "Ensure the matching public key is in the server user's ~/.ssh/authorized_keys (for example, with ssh-copy-id). " +
                "If the key is encrypted, verify its passphrase. " +
                "Password fallback is attempted only when a password is stored in this profile."
        } else {
            "SSH authentication failed for $endpoint: $reason. Verify the saved password or keyboard-interactive credentials."
        }
    }

    fun invalidateProfile(profile: SshProfile) {
        val key = getPoolKey(profile)
        globalLock.withLock {
            pool.remove(key)?.let { pooled ->
                pooled.lock.withLock {
                    try {
                        pooled.session.disconnect()
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun invalidateSession(profile: SshProfile, session: Session) {
        val key = getPoolKey(profile)
        val pooled = pool[key]
        if (pooled?.session === session && pool.remove(key, pooled)) {
            session.disconnect()
        }
    }

    fun closeAll() {
        globalLock.withLock {
            val sessions = pool.values.toList()
            pool.clear()
            sessions.forEach { pooled ->
                pooled.lock.withLock {
                    try {
                        pooled.session.disconnect()
                    } catch (_: Exception) {}
                }
            }
        }
    }
}
