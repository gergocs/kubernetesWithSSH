package com.kubernetes.ssh

object KubernetesYamlSanitizer {
    private const val LAST_APPLIED_ANNOTATION = "kubectl.kubernetes.io/last-applied-configuration"
    private val metadataFieldsToRemove = setOf(
        "resourceVersion",
        "uid",
        "creationTimestamp",
        "generation",
        "selfLink",
        "managedFields"
    )
    private val clipboardHeaderPattern = Regex(
        "^(?:\\uFEFF)?(?:(?:Version|StartHTML|EndHTML|StartFragment|EndFragment|SourceURL):[^\\s\\n]+(?:[ \\t]+|\\n)*)+"
    )

    fun stripClipboardHeader(yaml: String): String {
        val normalized = normalizeLineEndings(yaml)
        return clipboardHeaderPattern.replaceFirst(normalized, "").trimStart('\n')
    }

    fun sanitizeForEdit(yaml: String): String {
        val lines = stripClipboardHeader(yaml).split('\n')
        val removed = BooleanArray(lines.size)

        fun removeBlock(start: Int, baseIndent: Int) {
            val end = findBlockEnd(lines, start, baseIndent)
            for (index in start until end) removed[index] = true
        }

        for (index in lines.indices) {
            if (removed[index]) continue

            val line = lines[index]
            val indent = indentation(line)
            val key = keyAtIndent(line, indent)

            if (indent == 0 && key == "status") {
                removeBlock(index, 0)
                continue
            }
            if (indent != 0 || key != "metadata") continue

            val metadataEnd = findBlockEnd(lines, index, 0)
            for (metadataIndex in index + 1 until metadataEnd) {
                if (removed[metadataIndex] || indentation(lines[metadataIndex]) != 2) continue

                val metadataKey = keyAtIndent(lines[metadataIndex], 2)
                if (metadataKey in metadataFieldsToRemove) {
                    removeBlock(metadataIndex, 2)
                } else if (metadataKey == "annotations") {
                    val annotationsEnd = findBlockEnd(lines, metadataIndex, 2)
                    val annotationEntries = (metadataIndex + 1 until annotationsEnd)
                        .filter { indentation(lines[it]) == 4 && keyAtIndent(lines[it], 4) != null }
                    val lastAppliedEntry = annotationEntries.firstOrNull {
                        keyAtIndent(lines[it], 4) == LAST_APPLIED_ANNOTATION
                    }
                    if (lastAppliedEntry != null) {
                        if (annotationEntries.size == 1) {
                            removeBlock(metadataIndex, 2)
                        } else {
                            removeBlock(lastAppliedEntry, 4)
                        }
                    }
                }
            }
        }

        return lines.indices
            .filterNot { removed[it] }
            .joinToString("\n") { lines[it] }
    }

    fun hasLastAppliedAnnotation(yaml: String): Boolean {
        val lines = stripClipboardHeader(yaml).split('\n')
        for (index in lines.indices) {
            if (indentation(lines[index]) != 0 || keyAtIndent(lines[index], 0) != "metadata") continue

            val metadataEnd = findBlockEnd(lines, index, 0)
            for (metadataIndex in index + 1 until metadataEnd) {
                if (indentation(lines[metadataIndex]) != 2 || keyAtIndent(lines[metadataIndex], 2) != "annotations") continue

                val annotationsEnd = findBlockEnd(lines, metadataIndex, 2)
                if ((metadataIndex + 1 until annotationsEnd).any {
                        indentation(lines[it]) == 4 && keyAtIndent(lines[it], 4) == LAST_APPLIED_ANNOTATION
                    }
                ) {
                    return true
                }
            }
            return false
        }
        return false
    }

    private fun normalizeLineEndings(yaml: String): String = yaml.replace("\r\n", "\n").replace('\r', '\n')

    private fun indentation(line: String): Int = line.takeWhile { it == ' ' }.length

    private fun keyAtIndent(line: String, expectedIndent: Int): String? {
        if (indentation(line) != expectedIndent) return null
        val trimmed = line.drop(expectedIndent)
        if (trimmed.isBlank() || trimmed.startsWith('#')) return null
        val separator = trimmed.indexOf(':')
        if (separator <= 0) return null
        return trimmed.substring(0, separator).trim().removeSurrounding("\"").removeSurrounding("'")
    }

    private fun findBlockEnd(lines: List<String>, start: Int, baseIndent: Int): Int {
        var index = start + 1
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) {
                index++
                continue
            }

            val indent = indentation(line)
            if (indent < baseIndent || (indent == baseIndent && !line.drop(indent).startsWith('#'))) break
            if (indent == baseIndent && line.drop(indent).startsWith('#')) break
            index++
        }
        return index
    }
}