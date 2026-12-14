package com.kubernetes.ui.dialogs

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.kubernetes.model.ConfigMapInfo
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import javax.swing.Action
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel

class ConfigMapDetailsDialog(
    project: Project,
    private val configMap: ConfigMapInfo
) : DialogWrapper(project, true, DialogWrapper.IdeModalityType.MODELESS) {

    private val dataTextArea = JBTextArea().apply {
        font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        isEditable = false
        caretPosition = 0
    }

    private val listModel = DefaultListModel<String>()
    private val keyList = JBList(listModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
    }

    init {
        title = "ConfigMap: ${configMap.name} (${configMap.namespace})"
        init()
        loadDataKeys()
    }

    private fun loadDataKeys() {
        listModel.clear()
        configMap.keys.forEach { listModel.addElement(it) }
        if (listModel.isEmpty) {
            configMap.data.keys.forEach { listModel.addElement(it) }
        }
        if (!listModel.isEmpty) {
            keyList.selectedIndex = 0
            val key = listModel.get(0)
            dataTextArea.text = configMap.data[key] ?: "<Binary or Empty Content>"
            dataTextArea.caretPosition = 0
        } else {
            dataTextArea.text = "<No data keys in this ConfigMap>"
        }

        keyList.addListSelectionListener {
            val selected = keyList.selectedValue
            if (selected != null) {
                dataTextArea.text = configMap.data[selected] ?: "<Binary or Empty Content>"
                dataTextArea.caretPosition = 0
            }
        }
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(BorderLayout(0, 6))
        panel.preferredSize = Dimension(820, 560)
        panel.border = JBUI.Borders.empty(4)

        val tabbedPane = JBTabbedPane()

        // Tab 1: Key-Value Data Viewer
        val dataViewerPanel = JPanel(BorderLayout(6, 6)).apply {
            val keyPanel = JPanel(BorderLayout()).apply {
                add(JBLabel("Keys (${configMap.dataCount}):").apply { border = JBUI.Borders.empty(2, 4) }, BorderLayout.NORTH)
                add(JBScrollPane(keyList), BorderLayout.CENTER)
                preferredSize = Dimension(220, 400)
            }

            val contentPanel = JPanel(BorderLayout()).apply {
                add(JBLabel("Data Content:").apply { border = JBUI.Borders.empty(2, 4) }, BorderLayout.NORTH)
                add(JBScrollPane(dataTextArea), BorderLayout.CENTER)
            }

            val splitter = JBSplitter(false, 0.3f).apply {
                firstComponent = keyPanel
                secondComponent = contentPanel
            }
            add(splitter, BorderLayout.CENTER)
        }

        tabbedPane.addTab("Data Entries", AllIcons.Nodes.Property, dataViewerPanel)

        panel.add(tabbedPane, BorderLayout.CENTER)

        return panel
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction)
    }
}
