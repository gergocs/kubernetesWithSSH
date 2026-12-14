package com.kubernetes.ui.dialogs

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.kubernetes.cache.KubernetesDataCache
import com.kubernetes.model.SshProfile
import com.kubernetes.ssh.KubernetesSshClient
import com.kubernetes.ssh.KubernetesYamlSanitizer
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

object ResourceYamlEditor {
    private val filesByProject = WeakHashMap<Project, MutableMap<String, LightVirtualFile>>()

    fun open(
        project: Project,
        profile: SshProfile,
        resourceType: String,
        namespace: String,
        resourceName: String,
        onResourceUpdated: (() -> Unit)? = null
    ) {
        val cachedYaml = KubernetesDataCache.getYaml(profile.id, namespace, resourceType, resourceName)
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                val result = KubernetesSshClient(profile).getResourceYaml(resourceType.lowercase(), namespace, resourceName)
                invokeOnEdt(project) {
                    if (result.isSuccess) {
                        KubernetesDataCache.putYaml(profile.id, namespace, resourceType, resourceName, result.output)
                        showEditor(project, profile, resourceType, namespace, resourceName, result.output, onResourceUpdated)
                    } else if (cachedYaml != null) {
                        showEditor(project, profile, resourceType, namespace, resourceName, cachedYaml, onResourceUpdated)
                    } else {
                        val error = result.error.ifBlank { result.output }
                        Messages.showErrorDialog(project, "Error loading $resourceType YAML:\n$error", "Load YAML Failed")
                    }
                }
            } catch (e: Exception) {
                invokeOnEdt(project) {
                    if (cachedYaml != null) {
                        showEditor(project, profile, resourceType, namespace, resourceName, cachedYaml, onResourceUpdated)
                    } else {
                        Messages.showErrorDialog(
                            project,
                            "Error loading $resourceType YAML:\n${e.message ?: "Unknown error"}",
                            "Load YAML Failed"
                        )
                    }
                }
            }
        }
    }

    private fun showEditor(
        project: Project,
        profile: SshProfile,
        resourceType: String,
        namespace: String,
        resourceName: String,
        yaml: String,
        onResourceUpdated: (() -> Unit)?
    ) {
        if (project.isDisposed) return

        val key = listOf(profile.id, namespace, resourceType.lowercase(), resourceName).joinToString("\u0000")
        val editableYaml = KubernetesYamlSanitizer.sanitizeForEdit(yaml)
        val file = synchronized(filesByProject) {
            val projectFiles = filesByProject.getOrPut(project) { mutableMapOf() }
            projectFiles.getOrPut(key) {
                val fileName = listOf(resourceName, resourceType, namespace)
                    .joinToString("-") { it.replace(Regex("[^A-Za-z0-9._-]"), "_") } + ".yaml"
                val fileType = FileTypeManager.getInstance().getFileTypeByFileName(fileName)
                LightVirtualFile(fileName, fileType, editableYaml)
            }
        }

        val textEditor = FileEditorManager.getInstance(project).openFile(file, true)
            .filterIsInstance<TextEditor>()
            .firstOrNull()
        val editor = textEditor?.editor ?: return
        updateDocument(project, editor.document, editableYaml)
        val saveConfig = AtomicBoolean(KubernetesYamlSanitizer.hasLastAppliedAnnotation(yaml))
        editor.setHeaderComponent(
            createHeader(project, profile, resourceType, namespace, resourceName, editor, saveConfig, onResourceUpdated)
        )
    }

    private fun createHeader(
        project: Project,
        profile: SshProfile,
        resourceType: String,
        namespace: String,
        resourceName: String,
        editor: com.intellij.openapi.editor.Editor,
        saveConfig: AtomicBoolean,
        onResourceUpdated: (() -> Unit)?
    ): JComponent {
        val statusLabel = JBLabel(" ")
        val isBusy = AtomicBoolean(false)
        lateinit var dryRunButton: JButton
        lateinit var applyButton: JButton

        fun runApply(dryRun: Boolean) {
            val content = KubernetesYamlSanitizer.sanitizeForEdit(
                KubernetesYamlSanitizer.stripClipboardHeader(editor.document.text)
            )
            if (content.isBlank()) {
                Messages.showWarningDialog(project, "YAML content cannot be empty.", "Empty YAML")
                return
            }

            val actionName = if (dryRun) "Dry Run" else "Apply"
            if (!dryRun) {
                val confirmation = Messages.showYesNoDialog(
                    project,
                    "Apply the modified YAML for $resourceType '$resourceName' in namespace '$namespace'?",
                    "Confirm Apply",
                    Messages.getQuestionIcon()
                )
                if (confirmation != Messages.YES) return
            }
            if (!isBusy.compareAndSet(false, true)) return

            statusLabel.text = "Running $actionName..."
            dryRunButton.isEnabled = false
            applyButton.isEnabled = false
            ApplicationManager.getApplication().executeOnPooledThread {
                try {
                    val client = KubernetesSshClient(profile)
                    val result = client.replaceResourceYaml(namespace, content, dryRun, saveConfig.get())
                    val refreshedYaml = if (result.isSuccess && !dryRun) {
                        try {
                            client.getResourceYaml(resourceType.lowercase(), namespace, resourceName)
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                    invokeOnEdt(project) {
                        isBusy.set(false)
                        dryRunButton.isEnabled = true
                        applyButton.isEnabled = true
                        val output = if (result.isSuccess) result.output else result.error.ifBlank { result.output }
                        if (result.isSuccess) {
                            statusLabel.text = "$actionName successful."
                            if (!dryRun) {
                                KubernetesDataCache.invalidateNamespace(profile.id, namespace)
                                if (refreshedYaml?.isSuccess == true) {
                                    KubernetesDataCache.putYaml(
                                        profile.id,
                                        namespace,
                                        resourceType,
                                        resourceName,
                                        refreshedYaml.output
                                    )
                                    saveConfig.set(KubernetesYamlSanitizer.hasLastAppliedAnnotation(refreshedYaml.output))
                                    updateDocument(
                                        project,
                                        editor.document,
                                        KubernetesYamlSanitizer.sanitizeForEdit(refreshedYaml.output)
                                    )
                                }
                                onResourceUpdated?.invoke()
                            }
                            val refreshMessage = if (!dryRun && result.isSuccess && refreshedYaml?.isSuccess != true) {
                                " The resource was saved, but its latest YAML could not be reloaded."
                            } else {
                                ""
                            }
                            Messages.showInfoMessage(
                                project,
                                "$actionName succeeded${if (output.isBlank()) "." else ":\n$output"}$refreshMessage",
                                "$actionName Success"
                            )
                        } else {
                            statusLabel.text = "$actionName failed."
                            Messages.showErrorDialog(project, "$actionName failed:\n$output", "$actionName Failed")
                        }
                    }
                } catch (e: Exception) {
                    invokeOnEdt(project) {
                        isBusy.set(false)
                        dryRunButton.isEnabled = true
                        applyButton.isEnabled = true
                        statusLabel.text = "$actionName failed."
                        Messages.showErrorDialog(
                            project,
                            "$actionName failed:\n${e.message ?: "Unknown error"}",
                            "$actionName Error"
                        )
                    }
                }
            }
        }

        dryRunButton = JButton("Dry Run", AllIcons.Actions.CheckOut).apply {
            addActionListener { runApply(true) }
        }
        applyButton = JButton("Apply", AllIcons.Actions.Commit).apply {
            addActionListener { runApply(false) }
        }

        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
            add(dryRunButton)
            add(applyButton)
        }
        return JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(2, 8)
            add(statusLabel, BorderLayout.CENTER)
            add(actions, BorderLayout.EAST)
        }
    }

    private fun updateDocument(
        project: Project,
        document: com.intellij.openapi.editor.Document,
        content: String
    ) {
        if (document.text == content) return
        WriteCommandAction.runWriteCommandAction(project) {
            document.setText(content)
            FileDocumentManager.getInstance().saveDocument(document)
        }
    }

    private fun invokeOnEdt(project: Project, action: () -> Unit) {
        ApplicationManager.getApplication().invokeLater({
            if (!project.isDisposed) action()
        }, ModalityState.any())
    }
}