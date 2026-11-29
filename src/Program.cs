// NewsDesk: free FX, metals, index and oil news in one window.
// C# 5 only: build.ps1 compiles it with the csc.exe that ships with Windows
// (.NET Framework 4), so no $"", ?., => members, nameof or property initialisers.
// Keep the sources ASCII: write other characters as \u escapes.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

[assembly: AssemblyTitle("NewsDesk")]
[assembly: AssemblyProduct("NewsDesk")]
[assembly: AssemblyDescription("Free FX, metals, index and oil news in one window")]
[assembly: AssemblyInformationalVersion(Program.Version)]
[assembly: AssemblyFileVersion(Program.Version + ".0.0")]

static class Program
{
   public const string Version = "1.01";

   [DllImport("user32.dll")]
   static extern bool SetProcessDPIAware();

   [STAThread]
   static void Main(string[] args)
   {
      Web();
      if (args.Length == 2 && args[0] == "--check")
      {
         Environment.ExitCode = Checker.Run(args[1]);
         return;
      }
      bool first;
      using (Mutex one = new Mutex(true, "NewsDesk_one_instance", out first))
      {
         if (!first)
         {
            MessageBox.Show("NewsDesk is already running (its icon is by the clock).", "NewsDesk", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
         }
         try { SetProcessDPIAware(); } catch { }
         Application.EnableVisualStyles();
         Application.SetCompatibleTextRenderingDefault(false);
         Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
         Application.ThreadException += delegate(object s, ThreadExceptionEventArgs e)
         {
            MessageBox.Show(e.Exception.ToString(), "NewsDesk", MessageBoxButtons.OK, MessageBoxIcon.Error);
         };
         // --shot <folder>: opens normally, captures each tab after 25 s to shot_<n>.png, closes (for testing)
         string shots = args.Length == 2 && args[0] == "--shot" ? args[1] : null;
         // /minimized: started with Windows (the installer's "start when Windows starts")
         bool minimized = Array.IndexOf(args, "/minimized") >= 0;
         try { Application.Run(new MainForm(shots, minimized)); }
         catch (Exception ex) { MessageBox.Show(ex.ToString(), "NewsDesk", MessageBoxButtons.OK, MessageBoxIcon.Error); }
      }
   }

   static void Web()
   {
      try { ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072 | (SecurityProtocolType)12288; }   // TLS 1.2 | 1.3
      catch (NotSupportedException) { ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; }
      ServicePointManager.DefaultConnectionLimit = 8;
   }
}

//+------------------------------------------------------------------+
//| NewsDesk.exe --check report.txt: reads every feed once and       |
//| writes what it found (no window). Exit code = feeds that failed. |
//+------------------------------------------------------------------+
static class Checker
{
   public static int Run(string path)
   {
      Config.EnsureFiles();
      List<string> problems = new List<string>();
      List<FeedDef> defs = Config.LoadFeeds(problems);
      TagSet tags = Config.LoadTags(problems);
      StringBuilder sb = new StringBuilder();
      sb.AppendLine("NewsDesk " + Program.Version + " feed check, " + DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " local, "
         + DateTime.UtcNow.ToString("HH:mm") + " UTC");
      foreach (string p in problems) sb.AppendLine("PROBLEM " + p);

      sb.AppendLine();
      sb.AppendLine("Tag test:");
      string[] samples =
      {
         "USD/JPY rises as BoJ holds rates, yen weakest since July",
         "Fed's Waller: more cuts likely; gold jumps to record",
         "EURUSD slips below 1.05 after ECB rate decision",
         "Traders fed up with choppy markets",
         "U.S. stocks: S&P 500 and Nasdaq close higher, Dow flat",
         "OPEC+ agrees to delay output increase; Brent up 2%",
         "US ISM Manufacturing PMI Actual 48.2 (Forecast 48.5, Previous 48.7)",
         "Kiwi falls after RBNZ surprise cut",
         "Bank of Canada raises the policy rate by 25 basis points",
         "Federal Reserve issues FOMC statement"
      };
      foreach (string s in samples)
      {
         bool imp;
         string[] t = tags.Apply(s, null, out imp);
         sb.AppendLine("   [" + string.Join(" ", t) + (imp ? " !" : "") + "] " + s);
      }

      Dictionary<string, string> keys = new Dictionary<string, string>();
      int failed = 0;
      foreach (FeedDef d in defs)
      {
         FeedState st = new FeedState();
         st.Def = d;
         Stopwatch w = Stopwatch.StartNew();
         FetchResult r = FeedReader.Fetch(st);
         w.Stop();
         sb.AppendLine();
         if (r.Error != null)
         {
            failed++;
            sb.AppendLine(d.Name + ": FAILED, " + r.Error);
            continue;
         }
         if (r.Events != null)
         {
            int high = 0;
            foreach (CalEvent e in r.Events) if (e.Impact == "High") high++;
            sb.AppendLine(d.Name + ": OK, " + r.Events.Count + " events (" + high + " high impact), " + w.ElapsedMilliseconds + " ms");
            int shown = 0;
            foreach (CalEvent e in r.Events)
            {
               if (e.Impact != "High" || e.Time < DateTime.UtcNow || shown++ >= 4) continue;
               sb.AppendLine("   " + e.Time.ToLocalTime().ToString("ddd HH:mm") + " local  " + e.Currency + "  " + e.Title + "  f " + e.Forecast + "  p " + e.Previous);
            }
            continue;
         }
         int dated = 0, dup = 0, hid = 0;
         DateTime newest = DateTime.MinValue;
         foreach (RawItem x in r.Items)
         {
            if (tags.Hidden(x.Title)) hid++;
            if (x.HasTime)
            {
               dated++;
               if (x.Time > newest) newest = x.Time;
            }
            string key = FeedReader.Key(x.Title), other;
            if (keys.TryGetValue(key, out other)) { if (other != d.Name) dup++; }
            else keys[key] = d.Name;
         }
         sb.AppendLine(d.Name + ": OK, " + r.Items.Count + " items (" + dated + " dated), newest "
            + (newest == DateTime.MinValue ? "-" : newest.ToString("yyyy-MM-dd HH:mm") + " UTC")
            + ", " + dup + " already in an earlier feed, " + hid + " hidden, " + w.ElapsedMilliseconds + " ms");
         for (int i = 0; i < Math.Min(4, r.Items.Count); i++)
         {
            RawItem x = r.Items[i];
            bool imp;
            string[] t = tags.Apply(x.Title, d.Tags, out imp);
            sb.AppendLine("   " + (x.HasTime ? x.Time.ToString("MM-dd HH:mm") : "--:--      ") + " [" + string.Join(" ", t) + (imp ? " !" : "") + "] "
               + (x.Source != null ? x.Source + ": " : "") + x.Title);
            if (i == 0)
               sb.AppendLine("      link " + x.Link + "\r\n      summary " + x.Summary.Length + " chars: "
                  + FeedReader.OneLine(x.Summary.Length > 110 ? x.Summary.Substring(0, 110) + "..." : x.Summary));
         }
      }
      File.WriteAllText(path, sb.ToString(), new UTF8Encoding(false));
      return failed;
   }
}
