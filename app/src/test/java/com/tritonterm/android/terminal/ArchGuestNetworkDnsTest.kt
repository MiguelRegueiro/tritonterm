package com.tritonterm.android.terminal

import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchGuestNetworkDnsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun usesOnlyIpv6DnsServersThatHaveARouteAndDoNotNeedAScope() {
        val routed = InetAddress.getByName("2001:db8::53")
        val servers = listOf(
            InetAddress.getByName("192.0.2.53"),
            routed,
            InetAddress.getByName("2001:db8::54"),
            InetAddress.getByName("fe80::53"),
        )

        assertEquals(listOf("192.0.2.53"), ArchGuestNetworkDns.usableServers(servers) { false })
        assertEquals(
            listOf("192.0.2.53", "2001:db8:0:0:0:0:0:53"),
            ArchGuestNetworkDns.usableServers(servers) { it == routed || it.isLinkLocalAddress },
        )
    }

    @Test
    fun keepsValidatedUniqueSearchDomainsInResolverSafeForm() {
        assertEquals(
            listOf("home-example.ts.net", "lan"),
            ArchGuestNetworkDns.validatedSearchDomains(
                " home-example.ts.net. home-example.ts.net bad;nameserver-1.2.3.4 lan ",
            ),
        )
    }

    @Test
    fun replacesOldManagedConfigAndRemovesVpnSettingsOnTheNextNetwork() {
        val etc = temporary.newFolder("etc").toPath()
        val resolver = etc.resolve("resolv.conf")
        Files.write(resolver, "nameserver 8.8.8.8\nnameserver 1.1.1.1\n".toByteArray())
        val permissions = PosixFilePermissions.fromString("rw-r-----")
        Files.setPosixFilePermissions(resolver, permissions)
        val vpn = ArchGuestResolverFile.contents(listOf("100.100.100.100"), listOf("example.ts.net"))
        val wifi = ArchGuestResolverFile.contents(listOf("192.0.2.53"), emptyList())

        ArchGuestResolverFile.update(etc.parent, vpn)
        assertEquals(listOf("search example.ts.net", "nameserver 100.100.100.100"), Files.readAllLines(resolver).drop(1))
        Files.newBufferedReader(resolver).use { previous ->
            ArchGuestResolverFile.update(etc.parent, wifi)
            assertEquals(vpn.trimEnd().lines(), previous.readLines())
        }
        assertEquals(listOf("nameserver 192.0.2.53"), Files.readAllLines(resolver).drop(1))
        assertEquals(permissions, Files.getPosixFilePermissions(resolver))
        assertEquals(listOf("resolv.conf"), etc.toFile().list()!!.toList())
    }

    @Test
    fun identicalConfigKeepsTheExistingFile() {
        val etc = temporary.newFolder("etc").toPath()
        val resolver = etc.resolve("resolv.conf")
        val contents = ArchGuestResolverFile.contents(listOf("192.0.2.53"), emptyList())
        ArchGuestResolverFile.update(etc.parent, contents)
        val first = Files.readAttributes(resolver, BasicFileAttributes::class.java)

        ArchGuestResolverFile.update(etc.parent, contents)

        val second = Files.readAttributes(resolver, BasicFileAttributes::class.java)
        assertEquals(contents, Files.readAllBytes(resolver).decodeToString())
        assertEquals(first.fileKey(), second.fileKey())
        assertEquals(first.lastModifiedTime(), second.lastModifiedTime())
    }

    @Test
    fun preservesCustomFilesAndSymlinks() {
        val etc = temporary.newFolder("etc").toPath()
        val resolver = etc.resolve("resolv.conf")
        val custom = "nameserver 192.0.2.42\n"
        val managed = ArchGuestResolverFile.contents(listOf("192.0.2.53"), emptyList())
        Files.write(resolver, custom.toByteArray())
        ArchGuestResolverFile.update(etc.parent, managed)
        assertEquals(custom, Files.readAllBytes(resolver).decodeToString())

        val target = temporary.newFile("custom-resolver").toPath()
        Files.write(target, managed.toByteArray())
        Files.delete(resolver)
        Files.createSymbolicLink(resolver, target)
        ArchGuestResolverFile.update(etc.parent, ArchGuestResolverFile.contents(listOf("192.0.2.54"), emptyList()))
        assertTrue(Files.isSymbolicLink(resolver))
        assertEquals(managed, Files.readAllBytes(target).decodeToString())
    }
}
