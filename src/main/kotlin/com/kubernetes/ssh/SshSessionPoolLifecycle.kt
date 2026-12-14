package com.kubernetes.ssh

import com.intellij.openapi.Disposable

class SshSessionPoolLifecycle : Disposable {
    override fun dispose() {
        SshSessionPool.closeAll()
    }
}