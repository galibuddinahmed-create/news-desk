// NewsDesk's settings files, all in %APPDATA%\NewsDesk:
//   feeds.txt     the feeds to read (written from defaults\feeds.txt on first run)
//   tags.txt      the words that tag a headline USD, XAU, US500 ... (from defaults\tags.txt)
//   settings.txt  window place and filters
//   items.tsv     the headlines of the last 7 days, so a restart keeps them
//   calendar.json the last ForexFactory calendar read
// C# 5 only (see Program.cs).
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Text;
using System.Text.RegularExpressions;

class FeedDef
{
   public string Name, Kind, Url;
   public int Every;               // seconds between checks
   public string[] Tags;           // added to every headline from this feed
   public bool ViaGoogle;          // news.google.com: the publisher is in each item's <source>
}

//+------------------------------------------------------------------+
class TagRule
{
   public string Tag;
   public Regex Re;
}

//+------------------------------------------------------------------+
//| The tags of tags.txt, in its order. "!" marks a headline as      |
//| important instead of tagging it; "-" hides it.                   |
//+------------------------------------------------------------------+
class TagSet
{
   public List<TagRule> Rules = new List<TagRule>();
   public List<string> Order = new List<string>();     // the Market list: every tag but "!" and "-"
   List<TagRule> hide = new List<TagRule>();
   HashSet<string> ccy = new HashSet<string>();        // three-letter tags, for EURUSD-style pairs
   static readonly Regex Pair = new Regex(@"(?<![A-Za-z0-9])([A-Z]{3})/?([A-Z]{3})(?![A-Za-z0-9])", RegexOptions.CultureInvariant);

   public bool Hidden(string title)
   {
      foreach (TagRule r in hide)
         if (r.Re.IsMatch(title)) return true;
      return false;
   }

   public void Add(TagRule r)
   {
      if (r.Tag == "-")
      {
         hide.Add(r);
         return;
      }
      Rules.Add(r);
      if (r.Tag != "!" && !Order.Contains(r.Tag)) Order.Add(r.Tag);
      if (r.Tag.Length == 3 && r.Tag.ToUpperInvariant() == r.Tag) ccy.Add(r.Tag);
   }

   public string[] Apply(string title, string[] extra, out bool important)
   {
      important = false;
      List<string> t = new List<string>();
      if (extra != null)
         foreach (string x in extra)
            if (!t.Contains(x)) t.Add(x);
      foreach (TagRule r in Rules)
      {
         if (!r.Re.IsMatch(title)) continue;
         if (r.Tag == "!") important = true;
         else if (!t.Contains(r.Tag)) t.Add(r.Tag);
      }
      // EURUSD, USDJPY: both halves are currency tags
      foreach (Match m in Pair.Matches(title))
      {
         string a = m.Groups[1].Value, b = m.Groups[2].Value;
         if (!ccy.Contains(a) || !ccy.Contains(b)) continue;
         if (!t.Contains(a)) t.Add(a);
         if (!t.Contains(b)) t.Add(b);
      }
      t.Sort(delegate(string x, string y) { return Rank(x).CompareTo(Rank(y)); });
      return t.ToArray();
   }

   int Rank(string tag)
   {
      int i = Order.IndexOf(tag);
      return i < 0 ? int.MaxValue : i;
   }
}

//+------------------------------------------------------------------+
static class Config
{
   public static readonly string Dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "NewsDesk");
   public static string FeedsFile    { get { return Path.Combine(Dir, "feeds.txt"); } }
   public static string TagsFile     { get { return Path.Combine(Dir, "tags.txt"); } }
   public static string SettingsFile { get { return Path.Combine(Dir, "settings.txt"); } }
   public static string ItemsFile    { get { return Path.Combine(Dir, "items.tsv"); } }
   public static string CalendarFile { get { return Path.Combine(Dir, "calendar.json"); } }

   // the kinds of feed, in the order of the Show: boxes
   public static readonly string[] Kinds = { "Fast", "Wire", "Markets", "Commodities", "CB", "Research" };

   public static string KindLabel(string kind)
   {
      switch (kind)
      {
         case "Fast": return "Fast news";
         case "Wire": return "Wires";
         case "CB":   return "Central banks";
         default:     return kind;
      }
   }

   public static void EnsureFiles()
   {
      Directory.CreateDirectory(Dir);
      if (!File.Exists(FeedsFile)) WriteDefault("feeds.txt", FeedsFile);
      if (!File.Exists(TagsFile))  WriteDefault("tags.txt", TagsFile);
   }

   public static void WriteDefault(string name, string path)
   {
      File.WriteAllText(path, Default(name), new UTF8Encoding(false));
   }

   public static string Default(string name)
   {
      using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
      using (StreamReader r = new StreamReader(s, Encoding.UTF8))
         return r.ReadToEnd();
   }

   //+---------------------------------------------------------------+
   //| feeds.txt: name | kind | every (s) | tags | url                |
   //+---------------------------------------------------------------+
   public static List<FeedDef> LoadFeeds(List<string> problems)
   {
      List<FeedDef> list = new List<FeedDef>();
      HashSet<string> names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
      int n = 0;
      foreach (string raw in File.ReadAllLines(FeedsFile, Encoding.UTF8))
      {
         n++;
         string s = raw.Trim();
         if (s == "" || s.StartsWith("#")) continue;
         string[] p = s.Split('|');
         if (p.Length < 5)
         {
            problems.Add("feeds.txt line " + n + ": needs 5 parts separated by |");
            continue;
         }
         FeedDef f = new FeedDef();
         f.Name = p[0].Trim();
         f.Kind = p[1].Trim();
         int every;
         if (!int.TryParse(p[2].Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out every)) every = 300;
         // politeness floors: 30 s for a feed, 15 min for the calendar
         f.Every = Math.Max(f.Kind == "Calendar" ? 900 : 30, every);
         f.Tags = SplitList(p[3]);
         f.Url = string.Join("|", p, 4, p.Length - 4).Trim();
         if (f.Name == "" || !(f.Url.StartsWith("http://") || f.Url.StartsWith("https://")))
         {
            problems.Add("feeds.txt line " + n + ": needs a name and an http(s) address");
            continue;
         }
         if (!names.Add(f.Name))
         {
            problems.Add("feeds.txt line " + n + ": the name " + f.Name + " is used twice");
            continue;
         }
         f.ViaGoogle = f.Url.IndexOf("news.google.com", StringComparison.OrdinalIgnoreCase) >= 0;
         list.Add(f);
      }
      return list;
   }

   //+---------------------------------------------------------------+
   //| tags.txt: TAG = word, word, phrase                             |
   //+---------------------------------------------------------------+
   public static TagSet LoadTags(List<string> problems)
   {
      TagSet set = new TagSet();
      int n = 0;
      foreach (string raw in File.ReadAllLines(TagsFile, Encoding.UTF8))
      {
         n++;
         string s = raw.Trim();
         if (s == "" || s.StartsWith("#")) continue;
         int eq = s.IndexOf('=');
         if (eq <= 0)
         {
            problems.Add("tags.txt line " + n + ": expected TAG = word, word");
            continue;
         }
         string[] words = SplitList(s.Substring(eq + 1));
         if (words.Length == 0) continue;
         List<string> parts = new List<string>();
         foreach (string w in words) parts.Add(WordPattern(w));
         TagRule r = new TagRule();
         r.Tag = s.Substring(0, eq).Trim();
         try
         {
            r.Re = new Regex(@"(?<![\p{L}\p{N}])(?:" + string.Join("|", parts) + @")(?![\p{L}\p{N}])", RegexOptions.CultureInvariant);
         }
         catch (ArgumentException ex)
         {
            problems.Add("tags.txt line " + n + ": " + ex.Message);
            continue;
         }
         set.Add(r);
      }
      return set;
   }

   // a lower-case word matches in any case; one with capitals matches as
   // written or in all capitals (Fed = Fed or FED, not "fed up")
   static string WordPattern(string w)
   {
      string esc = Regex.Escape(w).Replace(@"\ ", @"\s+");
      if (w == w.ToLowerInvariant()) return "(?i:" + esc + ")";
      string up = w.ToUpperInvariant();
      if (up == w) return esc;
      return esc + "|" + Regex.Escape(up).Replace(@"\ ", @"\s+");
   }

   public static string[] SplitList(string s)
   {
      List<string> list = new List<string>();
      foreach (string x in s.Split(','))
      {
         string t = x.Trim();
         if (t != "") list.Add(t);
      }
      return list.ToArray();
   }
}

//+------------------------------------------------------------------+
//| settings.txt: key=value lines                                    |
//+------------------------------------------------------------------+
class Settings
{
   readonly Dictionary<string, string> d = new Dictionary<string, string>();

   public static Settings Load()
   {
      Settings s = new Settings();
      try
      {
         if (File.Exists(Config.SettingsFile))
            foreach (string line in File.ReadAllLines(Config.SettingsFile, Encoding.UTF8))
            {
               int eq = line.IndexOf('=');
               if (eq > 0) s.d[line.Substring(0, eq).Trim()] = line.Substring(eq + 1).Trim();
            }
      }
      catch (IOException) { }
      return s;
   }

   public void Save()
   {
      StringBuilder sb = new StringBuilder();
      foreach (KeyValuePair<string, string> kv in d) sb.AppendLine(kv.Key + "=" + kv.Value);
      try { File.WriteAllText(Config.SettingsFile, sb.ToString(), new UTF8Encoding(false)); }
      catch (IOException) { }
   }

   public string Get(string key, string def)
   {
      string v;
      return d.TryGetValue(key, out v) ? v : def;
   }

   public bool GetBool(string key, bool def)
   {
      string v = Get(key, null);
      return v == null ? def : v == "1";
   }

   public int GetInt(string key, int def)
   {
      int v;
      return int.TryParse(Get(key, ""), NumberStyles.Integer, CultureInfo.InvariantCulture, out v) ? v : def;
   }

   public void Set(string key, string v) { d[key] = v ?? ""; }
   public void Set(string key, bool v)   { d[key] = v ? "1" : "0"; }
   public void Set(string key, int v)    { d[key] = v.ToString(CultureInfo.InvariantCulture); }
}
