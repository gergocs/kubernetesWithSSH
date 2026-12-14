package com.kubernetes.ssh

import com.kubernetes.model.AuthType
import com.kubernetes.model.SshProfile
import com.jcraft.jsch.JSchException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SshSessionPoolTest {

    @Test
    fun testEquivalentProfilesShareSessionKey() {
        val profile = SshProfile(
            name = "Primary",
            host = "cluster.example.com",
            username = "operator",
            password = "secret"
        )

        assertEquals(
            SshSessionPool.getPoolKey(profile),
            SshSessionPool.getPoolKey(profile.copy(name = "Renamed"))
        )
    }

    @Test
    fun testDifferentPasswordsDoNotShareSessionKey() {
        val profile = SshProfile(
            host = "cluster.example.com",
            username = "operator",
            password = "first-secret"
        )

        assertFalse(
            SshSessionPool.getPoolKey(profile) ==
                SshSessionPool.getPoolKey(profile.copy(password = "second-secret"))
        )
    }

    @Test
    fun testDifferentPrivateKeyPassphrasesDoNotShareSessionKey() {
        val profile = SshProfile(
            host = "cluster.example.com",
            username = "operator",
            authType = AuthType.PRIVATE_KEY,
            privateKeyPath = "C:/keys/id_ed25519",
            passphrase = "first-secret"
        )

        assertFalse(
            SshSessionPool.getPoolKey(profile) ==
                SshSessionPool.getPoolKey(profile.copy(passphrase = "second-secret"))
        )
    }

    @Test
    fun testDescribeAuthFailureIncludesActionableGuidance() {
        val profile = SshProfile(
            host = "cluster.example.com",
            port = 2222,
            username = "operator",
            authType = AuthType.PRIVATE_KEY,
            privateKeyPath = "~/.ssh/id_ed25519"
        )

        val message = SshSessionPool.describeAuthFailure(profile, JSchException("Auth fail"))

        assertTrue(message.contains("operator@cluster.example.com:2222"))
        assertTrue(message.contains("~/.ssh/id_ed25519"))
        assertTrue(message.contains("authorized_keys"))
        assertTrue(message.contains("ssh-copy-id"))
        assertTrue(message.contains("passphrase"))
        assertTrue(message.contains("only when a password is stored"))
    }

    @Test
    fun testResolveKeyPathExpandsHomeAndStripsQuotes() {
        val expected = File(System.getProperty("user.home"), ".ssh/id_ed25519").path

        assertEquals(expected, SshSessionPool.resolveKeyPath("~/.ssh/id_ed25519"))
        assertEquals(expected, SshSessionPool.resolveKeyPath("\"~/.ssh/id_ed25519\""))
    }
}