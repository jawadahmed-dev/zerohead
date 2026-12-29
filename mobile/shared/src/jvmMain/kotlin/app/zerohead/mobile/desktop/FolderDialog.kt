package app.zerohead.mobile.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.GraphicsEnvironment
import java.io.File
import java.util.Base64
import javax.swing.JFileChooser

/**
 * The system's own dialog for a folder. Java has one only on a Mac, so Windows and Linux are asked
 * through a program, and Java's own window is there for a system without one.
 */
internal suspend fun chooseFolder(title: String, from: String?): String? {
    if (GraphicsEnvironment.isHeadless()) return null
    val start = from?.let(::File)?.takeIf(File::isDirectory) ?: File(System.getProperty("user.home"))
    val asked = when (Os.now) {
        Os.MAC -> return macFolder(title, start)
        Os.WINDOWS -> asked(windowsFolder(), mapOf("ZEROHEAD_TITLE" to title, "ZEROHEAD_START" to start.path, "ZEROHEAD_WINDOW" to "${DesktopWindow.handle()}"))
        Os.LINUX -> asked(listOf("zenity", "--file-selection", "--directory", "--title=$title", "--filename=${start.path}/"))
            ?: asked(listOf("kdialog", "--title", title, "--getexistingdirectory", start.path))
    }
    return if (asked != null) asked.folder else javaFolder(title, start)
}

/** What a dialog said. [folder] is null when it was closed without one. */
private class Answer(val folder: String?)

/** Null when the program is not there or does not work. It waits as long as the owner looks. */
private suspend fun asked(command: List<String>, words: Map<String, String> = emptyMap()): Answer? = withContext(Dispatchers.IO) {
    val process = runCatching {
        ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).apply { environment().putAll(words) }.start()
    }.getOrNull() ?: return@withContext null
    try {
        process.outputStream.close()
        val said = runInterruptible { process.inputStream.readBytes() }.decodeToString().trim()
        when (process.waitFor()) {
            0 -> said.takeIf { File(it).isDirectory }?.let(::Answer)
            1 -> Answer(null)
            else -> null
        }
    } finally {
        process.destroyForcibly()
    }
}

private fun macFolder(title: String, start: File): String? {
    System.setProperty("apple.awt.fileDialogForDirectories", "true")
    try {
        val dialog = FileDialog(DesktopWindow.frame, title, FileDialog.LOAD)
        dialog.directory = start.path
        dialog.isVisible = true
        return dialog.files.firstOrNull()?.path.also { dialog.dispose() }
    } finally {
        System.clearProperty("apple.awt.fileDialogForDirectories")
    }
}

private fun javaFolder(title: String, start: File): String? {
    val chooser = JFileChooser(start)
    chooser.dialogTitle = title
    chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    return if (chooser.showDialog(DesktopWindow.frame, "Select this folder") == JFileChooser.APPROVE_OPTION) chooser.selectedFile.path else null
}

/** Windows' newer dialog for files, told to take a folder. PowerShell is on every Windows. */
internal fun windowsFolder(): List<String> = listOf(
    "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-STA", "-WindowStyle", "Hidden",
    "-EncodedCommand", Base64.getEncoder().encodeToString(WINDOWS_FOLDER.toByteArray(Charsets.UTF_16LE)),
)

// 0x868: a folder, one that exists, and nothing that is not in the file system. 0x80058000: its whole path.
internal const val WINDOWS_FOLDER = """
${'$'}ErrorActionPreference = 'Stop'
try {
  [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding ${'$'}false
  Add-Type -TypeDefinition @'
using System; using System.Runtime.InteropServices;
[ComImport, Guid("43826d1e-e718-42ee-bc55-a1e261c37bfe"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IItem { void Bind(IntPtr a, ref Guid b, ref Guid c, out IntPtr d); void Parent(out IItem a); void Name(uint kind, [MarshalAs(UnmanagedType.LPWStr)] out string name); }
[ComImport, Guid("42f85136-db7e-439c-85f1-e4075d135fc8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IPicker {
  [PreserveSig] int Show(IntPtr window); void Types(uint n, IntPtr a); void Type(uint i); void GetType(out uint i); void Advise(IntPtr a, out uint b); void Unadvise(uint a);
  void Options(uint o); void GetOptions(out uint o); void DefaultFolder(IItem i); void Folder(IItem i); void GetFolder(out IItem i); void Selected(out IItem i);
  void FileName([MarshalAs(UnmanagedType.LPWStr)] string s); void GetFileName(out IntPtr s); void Title([MarshalAs(UnmanagedType.LPWStr)] string s);
  void OkLabel([MarshalAs(UnmanagedType.LPWStr)] string s); void NameLabel([MarshalAs(UnmanagedType.LPWStr)] string s); void Result(out IItem i);
}
[ComImport, Guid("DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7")] public class Picker { }
public static class Folders {
  [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)] static extern void SHCreateItemFromParsingName(string path, IntPtr a, ref Guid b, out IItem i);
  public static string Ask(string title, string start, long window) {
    IPicker p = (IPicker)new Picker(); uint o; p.GetOptions(out o); p.Options(o | 0x868); p.Title(title); p.OkLabel("Select this folder");
    try { Guid g = typeof(IItem).GUID; IItem s; SHCreateItemFromParsingName(start, IntPtr.Zero, ref g, out s); p.Folder(s); } catch { }
    int r = p.Show(new IntPtr(window)); if (r == unchecked((int)0x800704C7)) return null; Marshal.ThrowExceptionForHR(r);
    IItem i; p.Result(out i); string name; i.Name(0x80058000, out name); return name;
  }
}
'@
  if (${'$'}env:ZEROHEAD_ONLY_COMPILE) { [Console]::Out.Write('ok'); exit 0 }
  ${'$'}found = [Folders]::Ask(${'$'}env:ZEROHEAD_TITLE, ${'$'}env:ZEROHEAD_START, [long]${'$'}env:ZEROHEAD_WINDOW)
  if (${'$'}null -eq ${'$'}found) { exit 1 }
  [Console]::Out.Write(${'$'}found)
  exit 0
} catch { exit 2 }
"""
