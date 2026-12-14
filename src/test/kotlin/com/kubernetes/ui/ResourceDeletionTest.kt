package com.kubernetes.ui

import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import javax.swing.JComponent
import javax.swing.JTable
import javax.swing.KeyStroke

class ResourceDeletionTest {

    @Test
    fun testResourceTableDeleteKeyInvokesDeleteAction() {
        val table = JTable()
        val deleteKey = KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0)
        var deleteInvocations = 0
        installResourceDeleteKeyBinding(table) { deleteInvocations++ }

        val actionKey = table.getInputMap(JComponent.WHEN_FOCUSED).get(deleteKey)
        assertNotNull(actionKey)
        val action = table.actionMap.get(actionKey)
        assertNotNull(action)
        action!!.actionPerformed(ActionEvent(table, ActionEvent.ACTION_PERFORMED, actionKey.toString()))

        assertEquals(1, deleteInvocations)
    }

    @Test
    fun testDeletionExceptionBecomesVisibleFailureResult() {
        val result = executeResourceDeletion {
            throw IllegalStateException("SSH connection failed")
        }

        assertFalse(result.isSuccess)
        assertEquals(-1, result.exitCode)
        assertEquals("SSH connection failed", result.error)
    }
}