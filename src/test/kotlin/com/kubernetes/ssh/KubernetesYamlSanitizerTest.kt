package com.kubernetes.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KubernetesYamlSanitizerTest {
    @Test
    fun removesServerManagedMetadataAndStatusButKeepsUserFields() {
        val yaml = """
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: web
              namespace: default
              resourceVersion: "1537021"
              uid: 2d2cbdb9-8e67-4ae0-af35-43f96766e43a
              creationTimestamp: "2026-12-11T08:00:00Z"
              generation: 3
              selfLink: /apis/apps/v1/namespaces/default/deployments/web
              managedFields:
                - manager: kubectl-client-side-apply
                  operation: Update
              labels:
                app: web
              annotations:
                keep: value
                kubectl.kubernetes.io/last-applied-configuration: |
                  {"apiVersion":"apps/v1","kind":"Deployment"}
            spec:
              uid: user-defined-value
              replicas: 2
              template:
                metadata:
                  creationTimestamp: null
                spec:
                  containers:
                    - name: web
                      image: nginx
            status:
              availableReplicas: 2
              conditions:
                - type: Available
                  status: "True"
        """.trimIndent()

        val sanitized = KubernetesYamlSanitizer.sanitizeForEdit(yaml)

        assertTrue(sanitized.contains("name: web"))
        assertTrue(sanitized.contains("app: web"))
        assertTrue(sanitized.contains("keep: value"))
        assertTrue(sanitized.contains("uid: user-defined-value"))
        assertTrue(sanitized.contains("creationTimestamp: null"))
        assertTrue(sanitized.contains("image: nginx"))
        assertFalse(sanitized.contains("resourceVersion:"))
        assertFalse(sanitized.contains("uid: 2d2cbdb9"))
        assertFalse(sanitized.contains("creationTimestamp: \"2026"))
        assertFalse(sanitized.contains("generation:"))
        assertFalse(sanitized.contains("selfLink:"))
        assertFalse(sanitized.contains("managedFields:"))
        assertFalse(sanitized.contains("last-applied-configuration"))
        assertFalse(sanitized.contains("status:"))
        assertFalse(sanitized.contains("availableReplicas"))
    }

    @Test
    fun removesAnnotationsKeyWhenLastAppliedAnnotationWasTheOnlyEntry() {
        val yaml = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
              annotations:
                kubectl.kubernetes.io/last-applied-configuration: "{}"
            data:
              key: value
        """.trimIndent()

        val sanitized = KubernetesYamlSanitizer.sanitizeForEdit(yaml)

        assertFalse(sanitized.contains("annotations:"))
        assertTrue(sanitized.contains("data:"))
        assertTrue(sanitized.contains("key: value"))
    }

    @Test
    fun stripsClipboardHeaderWhetherFieldsShareALineOrUseSeparateLines() {
        val singleLineHeader = "Version:1.0 StartHTML:0000000128 EndHTML:0000000554 StartFragment:0000000128 EndFragment:0000000554 SourceURL:about:blank\napiVersion: v1\nkind: Pod"
        val multiLineHeader = "Version:1.0\r\nStartHTML:0000000128\r\nEndHTML:0000000554\r\nStartFragment:0000000128\r\nEndFragment:0000000554\r\nSourceURL:about:blank\r\napiVersion: v1\r\nkind: Pod"

        assertEquals("apiVersion: v1\nkind: Pod", KubernetesYamlSanitizer.stripClipboardHeader(singleLineHeader))
        assertEquals("apiVersion: v1\nkind: Pod", KubernetesYamlSanitizer.stripClipboardHeader(multiLineHeader))
    }

    @Test
    fun detectsLastAppliedAnnotationBeforeSanitizingAndNormalizesCrLf() {
        val yaml = "apiVersion: v1\r\nkind: ConfigMap\r\nmetadata:\r\n  name: settings\r\n  annotations:\r\n    kubectl.kubernetes.io/last-applied-configuration: \"{}\"\r\n"

        assertTrue(KubernetesYamlSanitizer.hasLastAppliedAnnotation(yaml))
        val sanitized = KubernetesYamlSanitizer.sanitizeForEdit(yaml)
        assertFalse(KubernetesYamlSanitizer.hasLastAppliedAnnotation(sanitized))
        assertFalse(sanitized.contains('\r'))
    }
}