// NewsDesk Setup: installs NewsDesk for the current Windows user (no admin), or removes it.
//   NewsDesk-Setup.exe                 the setup window
//   NewsDesk-Setup.exe /S              silent install: Start menu and desktop shortcuts, no autostart, opens NewsDesk
//   NewsDesk-Setup.exe /S /nolaunch    the same without opening NewsDesk
//   "Uninstall NewsDesk.exe" /uninstall [/S]
// Installs to %LOCALAPPDATA%\Programs\NewsDesk and registers with Settings > Apps (HKCU).
// The user's lists and headlines in %APPDATA%\NewsDesk are kept unless the uninstall is told otherwise.
// C# 5 only: build.ps1 compiles it with Windows' own csc.exe, with NewsDesk.exe embedded.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

static class Setup
{
   const string UninstKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\NewsDesk";
   const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

   public static string Dir         { get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "NewsDesk"); } }
   public static string Exe         { get { return Path.Combine(Dir, "NewsDesk.exe"); } }
   public static string Uninstaller { get { return Path.Combine(Dir, "Uninstall NewsDesk.exe"); } }
   public static string DataDir     { get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "NewsDesk"); } }
   public static string StartLink   { get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "NewsDesk.lnk"); } }
   public static string DesktopLink { get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "NewsDesk.lnk"); } }

   public static string InstalledVersion
   {
      get
      {
         using (RegistryKey k = Registry.CurrentUser.OpenSubKey(UninstKey))
            return k == null || !File.Exists(Exe) ? null : k.GetValue("DisplayVersion") as string;
      }
   }

   public static bool AutostartOn
   {
      get
      {
         using (RegistryKey k = Registry.CurrentUser.OpenSubKey(RunKey))
            return k != null && k.GetValue("NewsDesk") != null;
      }
   }

   //+---------------------------------------------------------------+
   //| A running NewsDesk locks its exe: close it (it saves on close) |
   //+---------------------------------------------------------------+
   public static bool CloseRunning(IWin32Window owner, bool ask)
   {
      Process[] ps = Process.GetProcessesByName("NewsDesk");
      if (ps.Length == 0) return true;
      if (ask && MessageBox.Show(owner, "NewsDesk is running. Close it now to carry on?", "NewsDesk Setup",
            MessageBoxButtons.OKCancel, MessageBoxIcon.Question) != DialogResult.OK) return false;
      foreach (Process p in ps)
      {
         try
         {
            p.CloseMainWindow();
            if (!p.WaitForExit(8000))
            {
               p.Kill();
               p.WaitForExit(3000);
            }
         }
         catch (Exception) { }
      }
      return true;
   }

   public static void Install(bool desktop, bool autostart)
   {
      Directory.CreateDirectory(Dir);
      using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("NewsDesk.exe"))
      using (FileStream f = File.Create(Exe))
         s.CopyTo(f);
      string self = Path.GetFullPath(Application.ExecutablePath);
      if (!string.Equals(self, Path.GetFullPath(Uninstaller), StringComparison.OrdinalIgnoreCase))
         File.Copy(self, Uninstaller, true);

      Shortcut(StartLink, Exe, "Free FX, metals, index and oil news");
      if (desktop) Shortcut(DesktopLink, Exe, "Free FX, metals, index and oil news");
      else if (File.Exists(DesktopLink)) File.Delete(DesktopLink);

      long size = (new FileInfo(Exe).Length + new FileInfo(Uninstaller).Length) / 1024;
      using (RegistryKey k = Registry.CurrentUser.CreateSubKey(UninstKey))
      {
         k.SetValue("DisplayName", "NewsDesk");
         k.SetValue("DisplayVersion", SetupInfo.Version);
         k.SetValue("Publisher", "Galib");
         k.SetValue("DisplayIcon", Exe + ",0");
         k.SetValue("InstallLocation", Dir);
         k.SetValue("UninstallString", "\"" + Uninstaller + "\" /uninstall");
         k.SetValue("QuietUninstallString", "\"" + Uninstaller + "\" /uninstall /S");
         k.SetValue("NoModify", 1, RegistryValueKind.DWord);
         k.SetValue("NoRepair", 1, RegistryValueKind.DWord);
         k.SetValue("EstimatedSize", (int)size, RegistryValueKind.DWord);
      }
      using (RegistryKey k = Registry.CurrentUser.CreateSubKey(RunKey))
      {
         if (autostart) k.SetValue("NewsDesk", "\"" + Exe + "\" /minimized");
         else k.DeleteValue("NewsDesk", false);
      }
   }

   public static void Uninstall(bool deleteData)
   {
      foreach (string l in new string[] { StartLink, DesktopLink })
         if (File.Exists(l)) File.Delete(l);
      using (RegistryKey k = Registry.CurrentUser.OpenSubKey(RunKey, true))
         if (k != null) k.DeleteValue("NewsDesk", false);
      Registry.CurrentUser.DeleteSubKeyTree(UninstKey, false);
      if (File.Exists(Exe)) File.Delete(Exe);
      if (deleteData && Directory.Exists(DataDir)) Directory.Delete(DataDir, true);
      // this program may be the uninstaller inside Dir: a hidden cmd removes it once it has exited
      string self = Path.GetFullPath(Application.ExecutablePath);
      if (self.StartsWith(Path.GetFullPath(Dir) + "\\", StringComparison.OrdinalIgnoreCase))
      {
         ProcessStartInfo p = new ProcessStartInfo("cmd.exe",
            "/c ping 127.0.0.1 -n 3 >nul & del /f /q \"" + self + "\" & rmdir /q \"" + Dir + "\"");
         p.WindowStyle = ProcessWindowStyle.Hidden;
         p.CreateNoWindow = true;
         p.UseShellExecute = false;
         Process.Start(p);
      }
      else
      {
         if (File.Exists(Uninstaller)) File.Delete(Uninstaller);
         if (Directory.Exists(Dir) && Directory.GetFileSystemEntries(Dir).Length == 0) Directory.Delete(Dir);
      }
   }

   // a .lnk through the Windows Script Host (late bound: no interop assembly needed)
   static void Shortcut(string lnk, string target, string description)
   {
      Type t = Type.GetTypeFromProgID("WScript.Shell");
      object shell = Activator.CreateInstance(t);
      try
      {
         object l = t.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { lnk });
         Type lt = l.GetType();
         lt.InvokeMember("TargetPath", BindingFlags.SetProperty, null, l, new object[] { target });
         lt.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, l, new object[] { Path.GetDirectoryName(target) });
         lt.InvokeMember("Description", BindingFlags.SetProperty, null, l, new object[] { description });
         lt.InvokeMember("IconLocation", BindingFlags.SetProperty, null, l, new object[] { target + ",0" });
         lt.InvokeMember("Save", BindingFlags.InvokeMethod, null, l, null);
         Marshal.FinalReleaseComObject(l);
      }
      finally
      {
         Marshal.FinalReleaseComObject(shell);
      }
   }

   public static void Launch()
   {
      ProcessStartInfo p = new ProcessStartInfo(Exe);
      p.WorkingDirectory = Dir;
      p.UseShellExecute = true;
      Process.Start(p);
   }
}

//+------------------------------------------------------------------+
class SetupForm : Form
{
   readonly float k;
   readonly CheckBox desktop = new CheckBox(), autostart = new CheckBox(), launch = new CheckBox();
   readonly Button install = new Button(), cancel = new Button();
   readonly Label status = new Label();
   bool done;

   int S(int px) { return (int)Math.Round(px * k); }

   public SetupForm()
   {
      Text = "NewsDesk " + SetupInfo.Version + " Setup";
      Font = new Font("Segoe UI", 9f);
      AutoScaleMode = AutoScaleMode.None;
      using (Graphics g = Graphics.FromHwnd(IntPtr.Zero)) k = g.DpiX / 96f;
      try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch (Exception) { }
      FormBorderStyle = FormBorderStyle.FixedDialog;
      MaximizeBox = false;
      MinimizeBox = false;
      StartPosition = FormStartPosition.CenterScreen;
      ClientSize = new Size(S(500), S(330));

      TableLayoutPanel t = new TableLayoutPanel();
      t.Dock = DockStyle.Fill;
      t.Padding = new Padding(S(16));
      t.ColumnCount = 1;
      t.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

      Label head = new Label();
      head.AutoSize = true;
      head.Font = new Font("Segoe UI", 14f, FontStyle.Bold);
      head.Text = "NewsDesk " + SetupInfo.Version;
      Label about = new Label();
      about.AutoSize = true;
      about.MaximumSize = new Size(S(468), 0);
      about.Margin = new Padding(0, S(4), 0, S(10));
      string was = Setup.InstalledVersion;
      about.Text = "Free FX, metals, index and oil news in one window.\n\n"
         + "Installs for you only (no admin needed) in\n" + Setup.Dir + "\n\n"
         + (was != null ? "Version " + was + " is installed: this replaces it. Your feeds, tags and saved headlines are kept."
                        : "Adds NewsDesk to the Start menu. Remove it any time from Settings > Apps.");

      desktop.Text = "Desktop shortcut";
      desktop.Checked = was == null || File.Exists(Setup.DesktopLink);
      autostart.Text = "Start NewsDesk when Windows starts (minimised)";
      autostart.Checked = Setup.AutostartOn;
      launch.Text = "Open NewsDesk when done";
      launch.Checked = true;
      foreach (CheckBox c in new CheckBox[] { desktop, autostart, launch })
      {
         c.AutoSize = true;
         c.Margin = new Padding(0, S(2), 0, S(2));
      }
      status.AutoSize = true;
      status.MaximumSize = new Size(S(468), 0);
      status.Margin = new Padding(0, S(8), 0, 0);

      FlowLayoutPanel buttons = new FlowLayoutPanel();
      buttons.FlowDirection = FlowDirection.RightToLeft;
      buttons.Dock = DockStyle.Fill;
      buttons.AutoSize = true;
      install.Text = was != null ? "Update" : "Install";
      cancel.Text = "Cancel";
      foreach (Button b in new Button[] { cancel, install })
      {
         b.AutoSize = true;
         b.Padding = new Padding(S(10), S(2), S(10), S(2));
         buttons.Controls.Add(b);
      }
      install.Click += delegate { DoInstall(); };
      cancel.Click += delegate { Close(); };
      AcceptButton = install;
      CancelButton = cancel;

      t.RowCount = 8;
      for (int i = 0; i < 6; i++) t.RowStyles.Add(new RowStyle(SizeType.AutoSize));
      t.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
      t.RowStyles.Add(new RowStyle(SizeType.AutoSize));
      t.Controls.Add(head, 0, 0);
      t.Controls.Add(about, 0, 1);
      t.Controls.Add(desktop, 0, 2);
      t.Controls.Add(autostart, 0, 3);
      t.Controls.Add(launch, 0, 4);
      t.Controls.Add(status, 0, 5);
      t.Controls.Add(buttons, 0, 7);
      Controls.Add(t);
   }

   void DoInstall()
   {
      if (done) { Close(); return; }
      if (!Setup.CloseRunning(this, true)) return;
      install.Enabled = false;
      cancel.Enabled = false;
      status.Text = "Installing...";
      Refresh();
      try
      {
         Setup.Install(desktop.Checked, autostart.Checked);
      }
      catch (Exception ex)
      {
         status.ForeColor = Color.FromArgb(190, 0, 0);
         status.Text = "Could not install: " + ex.Message;
         install.Enabled = true;
         cancel.Enabled = true;
         return;
      }
      if (launch.Checked)
      {
         try { Setup.Launch(); } catch (Exception) { }
         Close();
         return;
      }
      done = true;
      status.Text = "Installed. Open NewsDesk from the Start menu" + (desktop.Checked ? " or the desktop." : ".");
      install.Text = "Close";
      install.Enabled = true;
   }
}

//+------------------------------------------------------------------+
static class Program
{
   [DllImport("user32.dll")]
   static extern bool SetProcessDPIAware();

   [STAThread]
   static int Main(string[] args)
   {
      List<string> a = new List<string>();
      foreach (string s in args) a.Add(s.ToLowerInvariant());
      bool silent = a.Contains("/s");
      try { SetProcessDPIAware(); } catch { }
      Application.EnableVisualStyles();
      Application.SetCompatibleTextRenderingDefault(false);
      try
      {
         if (a.Contains("/uninstall")) return Uninstall(silent);
         if (silent)
         {
            Setup.CloseRunning(null, false);
            Setup.Install(true, Setup.AutostartOn);
            if (!a.Contains("/nolaunch")) Setup.Launch();
            return 0;
         }
         Application.Run(new SetupForm());
         return 0;
      }
      catch (Exception ex)
      {
         if (!silent) MessageBox.Show(ex.Message, "NewsDesk Setup", MessageBoxButtons.OK, MessageBoxIcon.Error);
         return 1;
      }
   }

   static int Uninstall(bool silent)
   {
      bool deleteData = false;
      if (!silent)
      {
         if (MessageBox.Show("Remove NewsDesk from this PC?", "Uninstall NewsDesk",
               MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return 1;
         deleteData = MessageBox.Show("Also delete your feeds, tags and saved headlines?\n\n" + Setup.DataDir
               + "\n\nChoose No to keep them for a later install.", "Uninstall NewsDesk",
               MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) == DialogResult.Yes;
         if (!Setup.CloseRunning(null, true)) return 1;
      }
      else Setup.CloseRunning(null, false);
      Setup.Uninstall(deleteData);
      if (!silent) MessageBox.Show("NewsDesk has been removed.", "Uninstall NewsDesk", MessageBoxButtons.OK, MessageBoxIcon.Information);
      return 0;
   }
}
