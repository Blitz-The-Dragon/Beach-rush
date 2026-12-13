package dev.blitz.openhandsmobile

import android.content.Context
import android.system.Os
import android.util.Log
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

/**
 * The small Ubuntu environment the agent lives in.
 *
 * Ubuntu's base filesystem ships inside the APK (assets/rootfs.tgz). On first launch it is
 * unpacked into the app's private storage and run with proot, which makes it look like a normal
 * Linux machine to the programs inside, with no root access to the phone needed.
 */
class UbuntuEnv(private val ctx: Context) {

    private val files: File = ctx.filesDir
    val rootfs = File(files, "ubuntu")
    private val tmp = File(files, "tmp")
    private val libDir = File(files, "lib")
    private val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
    private val ohaDir = File(rootfs, ".oha")
    private val readyMarker = File(ohaDir, "rootfs-ready")

    fun isRootfsReady(): Boolean = readyMarker.exists()

    /** Unpacks the bundled Ubuntu base system. [progress] gets (entriesDone, entriesTotal). */
    fun extractRootfs(progress: (Int, Int) -> Unit) {
        if (rootfs.exists()) rootfs.deleteRecursively() // leftovers of an interrupted unpack
        rootfs.mkdirs()

        val total = try {
            ctx.assets.open("rootfs.count").bufferedReader().use { it.readText().trim().toInt() }
        } catch (e: Exception) {
            0
        }
        val dirModes = ArrayList<Pair<File, Int>>()
        val rootPath = rootfs.canonicalPath + File.separator

        val input = GZIPInputStream(BufferedInputStream(ctx.assets.open("rootfs.tgz"), 1 shl 16), 1 shl 16)
        TarArchiveInputStream(input).use { tar ->
            var count = 0
            while (true) {
                val entry: TarArchiveEntry = tar.nextEntry ?: break
                count++
                val name = entry.name.removePrefix("./").trimEnd('/')
                if (name.isEmpty() || name.split('/').any { it == ".." }) continue
                val out = File(rootfs, name)
                // Never write outside the environment, e.g. through an absolute symlink.
                if (!(out.parentFile!!.canonicalPath + File.separator).startsWith(rootPath)) {
                    Log.w(TAG, "Skipping $name: resolves outside the environment")
                    continue
                }
                when {
                    entry.isDirectory -> {
                        out.mkdirs()
                        dirModes += out to entry.mode
                    }
                    entry.isSymbolicLink -> {
                        out.parentFile?.mkdirs()
                        out.delete()
                        Os.symlink(entry.linkName, out.path)
                    }
                    entry.isLink -> { // hard link: copy the file it points to
                        val target = File(rootfs, entry.linkName.removePrefix("./"))
                        out.parentFile?.mkdirs()
                        out.delete()
                        if (target.isFile) {
                            target.copyTo(out, overwrite = true)
                            chmod(out, entry.mode or 0x180)
                        }
                    }
                    entry.isFile -> {
                        out.parentFile?.mkdirs()
                        out.delete()
                        FileOutputStream(out).use { tar.copyTo(it, 1 shl 16) }
                        chmod(out, entry.mode or 0x180) // keep owner read/write
                    }
                    else -> Unit // device nodes and FIFOs aren't needed under proot
                }
                if (count % 250 == 0) progress(count, total)
            }
            progress(total, total)
        }
        // Directory permissions last, so read-only folders didn't block their own contents.
        for ((dir, mode) in dirModes.asReversed()) chmod(dir, mode or 0x1C0)
    }

    /** Fixes Ubuntu up for life under proot. Cheap and idempotent: runs on every launch. */
    fun prepare() {
        tmp.mkdirs()
        libDir.mkdirs()
        ohaDir.mkdirs()

        // proot is linked against libtalloc.so.2; the APK can only ship it as libtalloc.so.
        val talloc = File(libDir, "libtalloc.so.2")
        talloc.delete()
        Os.symlink(File(nativeDir, "libtalloc.so").path, talloc.path)

        // Networking: Ubuntu's resolv.conf points at systemd, which doesn't run here.
        File(rootfs, "etc/resolv.conf").let {
            it.delete()
            it.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
        File(rootfs, "etc/hosts").writeText(
            "127.0.0.1   localhost\n::1         localhost ip6-localhost ip6-loopback\n"
        )
        File(rootfs, "etc/apt/apt.conf.d/99openhands-mobile").writeText(
            "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n"
        )
        File(rootfs, "tmp").let { it.mkdirs(); chmod(it, 0x3FF) } // 1777

        // Android hides some /proc files from apps; give programs harmless stand-ins.
        val fakeProc = File(ohaDir, "proc").apply { mkdirs() }
        File(fakeProc, "loadavg").writeText("0.12 0.07 0.02 2/165 765\n")
        File(fakeProc, "uptime").writeText("124.08 932.80\n")
        File(fakeProc, "version").writeText(
            "Linux version 6.1.0-openhands-mobile (proot@localhost) (gcc) #1 SMP PREEMPT\n"
        )
        File(fakeProc, "vmstat").writeText(FAKE_VMSTAT)
        File(fakeProc, "stat").writeText(fakeStat())
        File(ohaDir, "empty").mkdirs()

        // Helper scripts (setup, launcher, self-test), refreshed on every launch.
        val scriptDir = File(rootfs, "opt/pocket-coder").apply { mkdirs() }
        for (name in ctx.assets.list("scripts").orEmpty()) {
            val f = File(scriptDir, name)
            ctx.assets.open("scripts/$name").use { i -> f.outputStream().use { i.copyTo(it) } }
            chmod(f, 0x1ED) // 755
        }
        File(rootfs, "root/workspace").mkdirs()
        readyMarker.writeText("1\n")
    }

    /** Full command line that runs [inner] inside Ubuntu. */
    fun prootCommand(inner: List<String>): List<String> {
        val r = rootfs.path
        val cmd = mutableListOf(
            File(nativeDir, "libproot.so").path,
            "--kill-on-exit",
            "--link2symlink",
            "--root-id",
            "--sysvipc",
            "--rootfs=$r",
            "--cwd=/root",
            "--bind=/dev",
            "--bind=/proc",
            "--bind=/sys",
            "--bind=/dev/urandom:/dev/random",
            "--bind=$r/tmp:/dev/shm",
            "--bind=/proc/self/fd:/dev/fd",
            "--bind=/proc/self/fd/0:/dev/stdin",
            "--bind=/proc/self/fd/1:/dev/stdout",
            "--bind=/proc/self/fd/2:/dev/stderr",
        )
        for (name in listOf("loadavg", "stat", "uptime", "version", "vmstat")) {
            if (!readable("/proc/$name")) cmd += "--bind=${ohaDir.path}/proc/$name:/proc/$name"
        }
        if (File("/sys/fs/selinux").exists()) cmd += "--bind=${ohaDir.path}/empty:/sys/fs/selinux"
        cmd += listOf(
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LANG=C.UTF-8",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "TMPDIR=/tmp",
            "UV_LINK_MODE=copy",
            "PATH=/root/.opencode/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        )
        cmd += inner
        return cmd
    }

    /** Environment for the proot process itself (outside Ubuntu). */
    fun hostEnv(): Map<String, String> = mapOf(
        "PATH" to "/system/bin:/system/xbin",
        "HOME" to files.path,
        "TMPDIR" to tmp.path,
        "PROOT_TMP_DIR" to tmp.path,
        "PROOT_LOADER" to File(nativeDir, "libproot-loader.so").path,
        "LD_LIBRARY_PATH" to "${libDir.path}:${nativeDir.path}",
        "ANDROID_ROOT" to "/system",
        "ANDROID_DATA" to "/data",
        "LANG" to "C.UTF-8",
        "TERM" to "xterm-256color",
    )

    private fun readable(path: String): Boolean = try {
        File(path).inputStream().use { it.read() }
        true
    } catch (e: Exception) {
        false
    }

    private fun chmod(f: File, mode: Int) {
        try {
            Os.chmod(f.path, mode and 0xFFF)
        } catch (e: Exception) {
            try {
                Os.chmod(f.path, mode and 0x1FF) // without setuid/sticky bits
            } catch (_: Exception) {
            }
        }
    }

    private fun fakeStat(): String {
        val cpus = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val sb = StringBuilder("cpu  1957 0 2877 93280 262 342 254 87 0 0\n")
        for (i in 0 until cpus) sb.append("cpu$i 31 0 226 12027 82 10 4 9 0 0\n")
        sb.append("intr 63361 0 0 0 0 0 0 0 0 0\nctxt 38014093\nbtime 1694292441\n")
        sb.append("processes 26442\nprocs_running 1\nprocs_blocked 0\nsoftirq 75663 0 5903 6 25375 10774 0 243 11685 0 21677\n")
        return sb.toString()
    }

    companion object {
        const val TAG = "OHA"
        private const val FAKE_VMSTAT = "nr_free_pages 136341\nnr_zone_inactive_anon 191\n" +
            "nr_zone_active_anon 3215\nnr_zone_inactive_file 13563\nnr_zone_active_file 25349\n" +
            "nr_mlock 0\nnr_bounce 0\npgpgin 247926\npgpgout 0\npswpin 0\npswpout 0\n"
    }
}
