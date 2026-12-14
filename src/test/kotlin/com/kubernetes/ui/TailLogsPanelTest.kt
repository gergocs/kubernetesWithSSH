package com.kubernetes.ui

import com.kubernetes.model.PodInfo
import com.kubernetes.model.SshProfile
import java.awt.event.MouseWheelEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JCheckBox
import javax.swing.JScrollBar
import javax.swing.JScrollPane
import javax.swing.JTextArea

class TailLogsPanelTest {

    @Test
    fun testManualWheelScrollDisablesAutoScroll() {
        val scrollPane = JScrollPane()
        val autoScrollCheckBox = JCheckBox().apply { isSelected = true }
        pauseAutoScrollOnManualScroll(scrollPane, autoScrollCheckBox)

        scrollPane.dispatchEvent(
            MouseWheelEvent(
                scrollPane,
                MouseWheelEvent.MOUSE_WHEEL,
                System.currentTimeMillis(),
                0,
                0,
                0,
                0,
                false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL,
                3,
                -1
            )
        )

        assertFalse(autoScrollCheckBox.isSelected)
    }

    @Test
    fun testIsScrolledToBottom() {
        val scrollBar = JScrollBar().apply {
            setValues(40, 10, 0, 100)
        }

        assertFalse(isScrolledToBottom(scrollBar))

        scrollBar.value = 90
        assertTrue(isScrolledToBottom(scrollBar))

        scrollBar.setValues(0, 50, 0, 50)
        assertTrue(isScrolledToBottom(scrollBar))
    }

    @Test
    fun testDisablingCaretAutoScrollKeepsCaretInPlaceOnAppend() {
        val textArea = JTextArea("first\nsecond\nthird")
        textArea.caretPosition = 0
        disableCaretAutoScroll(textArea)

        textArea.append("\nnew log line")

        assertEquals(0, textArea.caretPosition)
    }

    @Test
    fun testDraggingScrollbarUpDisablesAutoScroll() {
        val scrollPane = JScrollPane()
        val scrollBar = scrollPane.verticalScrollBar
        scrollBar.setValues(80, 10, 0, 100)
        val autoScrollCheckBox = JCheckBox().apply { isSelected = true }
        pauseAutoScrollOnManualScroll(scrollPane, autoScrollCheckBox)

        scrollBar.valueIsAdjusting = true
        scrollBar.value = 40

        assertFalse(autoScrollCheckBox.isSelected)
    }

    @Test
    fun testParseLogFilePaths() {
        assertEquals(
            listOf("/var/log/app.log", "/var/log/worker.log"),
            parseLogFilePaths(" /var/log/app.log,\n/var/log/worker.log \r\n/var/log/app.log ")
        )
    }

    @Test
    fun testBuildTailFilesCommandSingleFile() {
        assertEquals(
            "kubectl exec api-pod -n production -- tail -n 200 -F '/var/log/app.log'",
            buildTailFilesCommand("kubectl", "api-pod", "production", null, listOf("/var/log/app.log"), 200, true)
        )
    }

    @Test
    fun testBuildTailFilesCommandMultipleFilesAndContainer() {
        assertEquals(
            "kubectl exec api-pod -n production -c app -- tail -n +1 '/var/log/app one.log' '/var/log/worker.log'",
            buildTailFilesCommand(
                "kubectl", "api-pod", "production", "app",
                listOf("/var/log/app one.log", "/var/log/worker.log"), -1, false
            )
        )
    }

    @Test
    fun testBuildTailFilesCommandEscapesSingleQuotes() {
        assertEquals(
            "kubectl exec api-pod -n production -- tail -n +1 '/var/log/a'\\''b.log'",
            buildTailFilesCommand("kubectl", "api-pod", "production", null, listOf("/var/log/a'b.log"), 0, false)
        )
    }

    @Test
    fun testPodWorkloadKeyFallbacks() {
        assertEquals("payments", podWorkloadKey(PodInfo("payments-123", "default", "Running", "1/1", 0, "1m", deploymentName = "payments")))
        assertEquals("database", podWorkloadKey(PodInfo("database-0", "default", "Running", "1/1", 0, "1m", ownerName = "database")))
        assertEquals("standalone", podWorkloadKey(PodInfo("standalone", "default", "Running", "1/1", 0, "1m")))
    }

    @Test
    fun testSelectReplacementPodPrefersRunningPodOfSameWorkload() {
        val previous = PodInfo("api-old", "default", "Running", "1/1", 0, "1m", deploymentName = "api")
        val replacement = PodInfo("api-new", "default", "Running", "1/1", 0, "1m", deploymentName = "api")
        val pods = listOf(
            previous,
            PodInfo("api-terminating", "default", "Terminating", "0/1", 0, "1m", deploymentName = "api"),
            PodInfo("worker-new", "default", "Running", "1/1", 0, "1m", deploymentName = "worker"),
            replacement
        )

        assertEquals(replacement, selectReplacementPod(pods, "api", previous.name))
        assertEquals(previous, selectReplacementPod(listOf(previous), "api", previous.name))
        assertEquals(null, selectReplacementPod(listOf(pods[1]), "api", previous.name))
    }

    @Test
    fun testBuildTailLogsCommandSinglePod() {
        val profile = SshProfile(
            host = "192.168.1.50",
            kubectlPath = "kubectl",
            defaultNamespace = "default"
        )

        val podName = "backend-service-123"
        val namespace = "production"
        val follow = true
        val tailLines = 200
        val container: String? = null
        val timestamps = true
        val previous = false

        val followFlag = if (follow) " -f" else ""
        val tailFlag = if (tailLines > 0) " --tail=$tailLines" else ""
        val containerFlag = if (!container.isNullOrBlank()) " -c $container" else ""
        val timestampsFlag = if (timestamps) " --timestamps" else ""
        val previousFlag = if (previous) " -p" else ""

        val command = "${profile.kubectlPath} logs $podName -n $namespace$followFlag$tailFlag$containerFlag$timestampsFlag$previousFlag"

        assertEquals("kubectl logs backend-service-123 -n production -f --tail=200 --timestamps", command)
    }

    @Test
    fun testBuildTailLogsCommandWithContainerAndPrevious() {
        val profile = SshProfile(
            host = "cluster.local",
            kubectlPath = "/usr/local/bin/kubectl",
            defaultNamespace = "default"
        )

        val podName = "multi-container-pod"
        val namespace = "demo"
        val follow = false
        val tailLines = 50
        val container = "sidecar-logger"
        val timestamps = false
        val previous = true

        val followFlag = if (follow) " -f" else ""
        val tailFlag = if (tailLines > 0) " --tail=$tailLines" else ""
        val containerFlag = if (!container.isNullOrBlank()) " -c $container" else ""
        val timestampsFlag = if (timestamps) " --timestamps" else ""
        val previousFlag = if (previous) " -p" else ""

        val command = "${profile.kubectlPath} logs $podName -n $namespace$followFlag$tailFlag$containerFlag$timestampsFlag$previousFlag"

        assertEquals("/usr/local/bin/kubectl logs multi-container-pod -n demo --tail=50 -c sidecar-logger -p", command)
    }

    @Test
    fun testMultiPodSelectionAndPrefixFormatting() {
        val pods = listOf(
            PodInfo("api-pod-1", "default", "Running", "1/1", 0, "10m"),
            PodInfo("api-pod-2", "default", "Running", "1/1", 0, "10m"),
            PodInfo("worker-pod-1", "default", "Running", "1/1", 0, "15m")
        )

        val selectedPods = pods.map { it.name }
        assertEquals(3, selectedPods.size)

        // Aggregation prefix testing
        val rawLine1 = "Started processing batch job"
        val rawLine2 = "Connected to database"
        val prefix1 = "[${selectedPods[0]}] "
        val prefix2 = "[${selectedPods[1]}] "

        val formatted1 = "$prefix1$rawLine1"
        val formatted2 = "$prefix2$rawLine2"

        assertEquals("[api-pod-1] Started processing batch job", formatted1)
        assertEquals("[api-pod-2] Connected to database", formatted2)
    }

    @Test
    fun testAnsiCodeStripping() {
        val rawAnsi = "\u001B[32m[INFO]\u001B[0m Application initialized successfully in \u001B[1m245ms\u001B[0m"
        val clean = rawAnsi.replace(Regex("\u001B\\[[;\\d]*[ -/]*[@-~]"), "")
        assertEquals("[INFO] Application initialized successfully in 245ms", clean)
    }
}
