package com.kubernetes.terminal

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.JBTerminalWidget
import com.intellij.ui.content.ContentFactory
import com.jediterm.core.util.TermSize
import com.jediterm.terminal.TtyConnector
import com.kubernetes.model.AuthType
import com.kubernetes.model.PodInfo
import com.kubernetes.model.SshProfile
import com.kubernetes.ssh.OpenedInteractiveChannel
import com.kubernetes.ssh.SshSessionPool
import org.jetbrains.plugins.terminal.JBTerminalSystemSettingsProvider
import org.jetbrains.plugins.terminal.TerminalView
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Utility responsible for launching pod terminal sessions in IntelliJ's built-in
 * Terminal tool window to maximize developer throughput and minimize context switching.
 */
object TerminalLauncher {

    /**
     * Constructs a safe, ready-to-execute SSH command string that logs into the remote host
     * and immediately invokes interactive `kubectl exec` into the target pod container.
     */
    fun buildSshCommand(
        profile: SshProfile,
        namespace: String,
        podName: String,
        container: String? = null,
        shell: String = "/bin/sh"
    ): String {
        val kubectlPath = profile.kubectlPath.ifBlank { "kubectl" }
        val containerFlag = if (!container.isNullOrBlank()) "-c $container" else ""
        val targetNs = if (namespace.isBlank()) profile.defaultNamespace.ifBlank { "default" } else namespace
        val targetShell = shell.ifBlank { "/bin/sh" }
        val remoteExec = "$kubectlPath exec -it -n $targetNs $podName $containerFlag -- $targetShell".trim().replace("  ", " ")

        val portFlag = if (profile.port != 22 && profile.port > 0) "-p ${profile.port}" else ""
        val keyFlag = if (profile.authType == AuthType.PRIVATE_KEY && profile.privateKeyPath.isNotBlank()) {
            "-i \"${profile.privateKeyPath.replace("\\", "/")}\""
        } else ""

        val userHost = if (profile.username.isNotBlank()) "${profile.username}@${profile.host}" else profile.host
        val extraFlags = listOf(portFlag, keyFlag, "-t").filter { it.isNotBlank() }.joinToString(" ")

        return if (extraFlags.isNotBlank()) {
            "ssh $extraFlags $userHost \"$remoteExec\""
        } else {
            "ssh $userHost \"$remoteExec\""
        }.trim().replace("  ", " ")
    }

    fun buildKubectlExecCommand(
        profile: SshProfile,
        namespace: String,
        podName: String,
        container: String? = null,
        shell: String = "/bin/sh"
    ): String {
        val kubectlPath = profile.kubectlPath.ifBlank { "kubectl" }
        val targetNs = if (namespace.isBlank()) profile.defaultNamespace.ifBlank { "default" } else namespace
        val targetShell = shell.ifBlank { "/bin/sh" }
        val args = mutableListOf(
            "&",
            shellQuote(kubectlPath),
            "exec",
            "-it",
            "-n",
            shellQuote(targetNs),
            shellQuote(podName)
        )
        if (!container.isNullOrBlank()) {
            args.addAll(listOf("-c", shellQuote(container)))
        }
        args.addAll(listOf("--", shellQuote(targetShell)))
        return args.joinToString(" ")
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "''")}'"

    /**
     * Checks if the built-in IntelliJ Terminal plugin is present and active.
     */
    fun isTerminalPluginAvailable(): Boolean {
        return try {
            Class.forName("org.jetbrains.plugins.terminal.TerminalView")
            true
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Opens an interactive pod terminal in IntelliJ's Terminal tool window using the pooled SSH session.
     * Returns true if the connection attempt was started, or false if the Terminal plugin is unavailable.
     */
    fun openInBuiltinTerminal(
        project: Project,
        profile: SshProfile,
        pod: PodInfo,
        container: String? = null,
        shell: String = "/bin/sh"
    ): Boolean {
        return try {
            val terminalToolWindow = ToolWindowManager.getInstance(project).getToolWindow("Terminal") ?: return false
            val tabName = if (!container.isNullOrBlank()) "Pod: ${pod.name} [$container]" else "Pod: ${pod.name}"
            val command = buildKubectlExecCommand(profile, pod.namespace, pod.name, container, shell)
            val application = ApplicationManager.getApplication()
            application.executeOnPooledThread {
                try {
                    val openedChannel = SshSessionPool.openInteractiveExecChannel(profile, command)
                    val connector = JschTtyConnector(openedChannel)
                    application.invokeLater {
                        if (project.isDisposed) {
                            connector.close()
                            return@invokeLater
                        }
                        val terminalDisposable = Disposer.newDisposable("Pod terminal: ${pod.name}")
                        try {
                            val widget = JBTerminalWidget(project, JBTerminalSystemSettingsProvider(), terminalDisposable)
                            widget.start(connector)
                            val content = ContentFactory.getInstance().createContent(widget, tabName, false)
                            content.setDisposer(terminalDisposable)
                            terminalToolWindow.contentManager.addContent(content)
                            terminalToolWindow.show()
                        } catch (e: Exception) {
                            Disposer.dispose(terminalDisposable)
                            connector.close()
                            Messages.showErrorDialog(project, "Unable to open pod terminal: ${e.message}", "Terminal Failed")
                        }
                    }
                } catch (e: Exception) {
                    application.invokeLater {
                        if (!project.isDisposed) {
                            Messages.showErrorDialog(project, "Unable to connect to pod terminal: ${e.message}", "Terminal Failed")
                        }
                    }
                }
            }
            true
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Main entry point for pod terminal access. Spawns interactive pod session directly in
     * IntelliJ's built-in Terminal.
     */
    fun openPodTerminal(
        project: Project,
        profile: SshProfile,
        pod: PodInfo,
        container: String? = null,
        shell: String = "/bin/sh"
    ): Boolean {
        return openInBuiltinTerminal(project, profile, pod, container, shell)
    }

    private class JschTtyConnector(openedChannel: OpenedInteractiveChannel) : TtyConnector {
        private val channel = openedChannel.channel
        private val output = openedChannel.output
        private val reader = InputStreamReader(output, StandardCharsets.UTF_8)
        private val input = openedChannel.input

        override fun read(buf: CharArray, offset: Int, length: Int): Int = reader.read(buf, offset, length)

        override fun write(bytes: ByteArray) {
            input.write(bytes)
            input.flush()
        }

        override fun write(string: String) = write(string.toByteArray(StandardCharsets.UTF_8))

        override fun isConnected(): Boolean = channel.isConnected && !channel.isClosed

        override fun ready(): Boolean = output.available() > 0

        override fun close() {
            try {
                reader.close()
            } catch (_: IOException) {}
            channel.disconnect()
        }

        override fun getName(): String = "SSH pod terminal"

        override fun waitFor(): Int {
            while (isConnected()) {
                Thread.sleep(100)
            }
            return channel.exitStatus
        }

        override fun resize(termSize: TermSize) {
            channel.setPtySize(termSize.columns, termSize.rows, 0, 0)
        }
    }
}
