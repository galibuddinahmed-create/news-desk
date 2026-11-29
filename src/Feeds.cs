// Reading feeds: HTTP (polite: ETag / Last-Modified, gzip, back-off on errors),
// RSS 2.0 / RSS 1.0 / Atom parsing, dates, and cleaning HTML out of the text.
// C# 5 only (see Program.cs).
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;
using System.Xml;

class NewsItem
{
   public string Key;                       // the headline, lower case, letters and digits only
   public DateTime Time;                    // UTC: published (first seen if the feed gives no time)
   public DateTime Seen;                    // UTC: first seen here
   public string Feed, Kind, Source;        // Source: the feed, or the publisher for Google News
   public string Title, Summary, Link;
   public List<string> Also = new List<string>();   // other feeds that had the same headline
   public string[] Tags = new string[0];
   public bool Important;                   // matched a "!" word in tags.txt
   public bool Hidden;                      // matched a "-" word in tags.txt: never shown
   public bool Unread;                      // new while running, not clicked yet
}

class RawItem
{
   public string Title, Link, Summary, Source;
   public DateTime Time;
   public bool HasTime;
}

class FeedState
{
   public FeedDef Def;
   public DateTime NextDue = DateTime.MinValue, LastCheck = DateTime.MinValue, Newest = DateTime.MinValue;
   public bool Busy, FirstDone;             // FirstDone: read once this run (no alerts on the first read)
   public int Fails, Count;
   public string ETag, LastModified, Status = "waiting";
}

class FetchResult
{
   public bool NotModified;
   public string Error;
   public int RetryAfter;
   public string ETag, LastModified;
   public byte[] Data;
   public List<RawItem> Items;
   public List<CalEvent> Events;
}

//+------------------------------------------------------------------+
static class FeedReader
{
   const string UserAgent = "NewsDesk/" + Program.Version + " (personal feed reader)";
   const int MaxBytes = 8 * 1024 * 1024;

   //+---------------------------------------------------------------+
   //| One check of one feed. Runs on a pool thread: reads st, never  |
   //| writes it.                                                     |
   //+---------------------------------------------------------------+
   public static FetchResult Fetch(FeedState st)
   {
      FetchResult r = new FetchResult();
      try
      {
         HttpWebRequest q = (HttpWebRequest)WebRequest.Create(st.Def.Url);
         q.UserAgent = UserAgent;
         q.Accept = "application/rss+xml, application/atom+xml, application/xml, text/xml, application/json, */*;q=0.5";
         q.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
         q.Timeout = 20000;
         q.ReadWriteTimeout = 20000;
         if (!string.IsNullOrEmpty(st.ETag)) q.Headers[HttpRequestHeader.IfNoneMatch] = st.ETag;
         if (!string.IsNullOrEmpty(st.LastModified))
         {
            try { q.IfModifiedSince = DateTime.Parse(st.LastModified, CultureInfo.InvariantCulture); }
            catch (FormatException) { }
         }
         using (HttpWebResponse resp = (HttpWebResponse)q.GetResponse())
         using (Stream s = resp.GetResponseStream())
         using (MemoryStream m = new MemoryStream())
         {
            byte[] buf = new byte[65536];
            int got;
            while ((got = s.Read(buf, 0, buf.Length)) > 0)
            {
               m.Write(buf, 0, got);
               if (m.Length > MaxBytes) throw new IOException("the feed is over 8 MB");
            }
            r.Data = m.ToArray();
            r.ETag = resp.Headers["ETag"];
            r.LastModified = resp.Headers["Last-Modified"];
         }
      }
      catch (WebException ex)
      {
         HttpWebResponse resp = ex.Response as HttpWebResponse;
         if (resp != null)
         {
            if (resp.StatusCode == HttpStatusCode.NotModified) r.NotModified = true;
            else
            {
               r.Error = "HTTP " + (int)resp.StatusCode + " " + resp.StatusDescription;
               int ra;
               if (int.TryParse(resp.Headers["Retry-After"], out ra)) r.RetryAfter = ra;
            }
            resp.Close();
         }
         else r.Error = ex.Status == WebExceptionStatus.Timeout ? "timed out" : ex.Message;
         return r;
      }
      catch (Exception ex)
      {
         r.Error = ex.Message;
         return r;
      }
      try
      {
         if (st.Def.Kind == "Calendar") r.Events = Calendar.Parse(r.Data);
         else r.Items = Parse(r.Data, st.Def);
      }
      catch (Exception ex)
      {
         r.Error = "could not read it: " + ex.Message;
         r.Items = null;
         r.Events = null;
      }
      return r;
   }

   //+---------------------------------------------------------------+
   public static List<RawItem> Parse(byte[] data, FeedDef f)
   {
      XmlDocument doc = Load(data);
      List<RawItem> list = new List<RawItem>();
      foreach (XmlNode n in doc.SelectNodes("//*[local-name()='item' or local-name()='entry']"))
      {
         RawItem it = new RawItem();
         it.Title = OneLine(Clean(Text(n, "title")));
         if (it.Title == "") continue;
         it.Link = Link(n);
         string sum = Text(n, "description");
         if (sum == "") sum = Text(n, "summary");
         if (sum == "") sum = Text(n, "encoded");
         if (sum == "") sum = Text(n, "content");
         it.Summary = Clean(sum);
         if (it.Summary.Length > 4000) it.Summary = it.Summary.Substring(0, 4000) + " ...";
         string d = Text(n, "pubDate");
         if (d == "") d = Text(n, "published");
         if (d == "") d = Text(n, "updated");
         if (d == "") d = Text(n, "date");
         it.HasTime = ParseDate(d, out it.Time);
         if (f.ViaGoogle)
         {
            // "Headline - Reuters": the publisher is in <source>; Google's description is only a link
            string src = OneLine(Clean(Text(n, "source")));
            if (src != "")
            {
               if (it.Title.EndsWith(" - " + src, StringComparison.OrdinalIgnoreCase))
                  it.Title = it.Title.Substring(0, it.Title.Length - src.Length - 3).TrimEnd();
               // "Bloomberg.com" and "Bloomberg" are the same publisher
               it.Source = string.Equals(src, f.Name + ".com", StringComparison.OrdinalIgnoreCase) ? f.Name : src;
            }
            it.Summary = "";
         }
         // "FinancialJuice: headline", and the SNB's "2026-11-26 - headline"
         string pre = f.Name + ":";
         if (it.Title.StartsWith(pre, StringComparison.OrdinalIgnoreCase)) it.Title = it.Title.Substring(pre.Length).Trim();
         it.Title = Regex.Replace(it.Title, @"^\d{4}-\d{2}-\d{2}\s+-\s+", "");
         if (it.Title != "") list.Add(it);
      }
      return list;
   }

   static XmlDocument Load(byte[] data)
   {
      XmlReaderSettings s = new XmlReaderSettings();
      s.DtdProcessing = DtdProcessing.Ignore;
      s.XmlResolver = null;
      s.CheckCharacters = false;
      XmlDocument doc = new XmlDocument();
      doc.XmlResolver = null;
      try
      {
         using (XmlReader r = XmlReader.Create(new MemoryStream(data), s)) doc.Load(r);
         return doc;
      }
      catch (XmlException)
      {
         // HTML entities (&nbsp;) or stray & in a feed: escape them and try again
         string text = Decode(data);
         text = Regex.Replace(text, @"&(?!(?:amp|lt|gt|quot|apos|#[0-9]+|#x[0-9a-fA-F]+);)", "&amp;");
         text = Regex.Replace(text, @"<!DOCTYPE[^>]*>", "", RegexOptions.IgnoreCase);
         text = Regex.Replace(text, @"^\s*<\?xml[^>]*\?>", "");
         doc = new XmlDocument();
         doc.XmlResolver = null;
         using (XmlReader r = XmlReader.Create(new StringReader(text), s)) doc.Load(r);
         return doc;
      }
   }

   static string Decode(byte[] data)
   {
      if (data.Length >= 3 && data[0] == 0xEF && data[1] == 0xBB && data[2] == 0xBF) return Encoding.UTF8.GetString(data, 3, data.Length - 3);
      if (data.Length >= 2 && data[0] == 0xFF && data[1] == 0xFE) return Encoding.Unicode.GetString(data, 2, data.Length - 2);
      string head = Encoding.ASCII.GetString(data, 0, Math.Min(300, data.Length));
      Match m = Regex.Match(head, "encoding=[\"']([A-Za-z0-9_\\-]+)[\"']");
      if (m.Success)
      {
         try { return Encoding.GetEncoding(m.Groups[1].Value).GetString(data); }
         catch (ArgumentException) { }
      }
      return Encoding.UTF8.GetString(data);
   }

   static string Text(XmlNode n, string name)
   {
      foreach (XmlNode c in n.ChildNodes)
         if (c.NodeType == XmlNodeType.Element && c.LocalName == name) return c.InnerText.Trim();
      return "";
   }

   static string Link(XmlNode n)
   {
      string other = null;
      foreach (XmlNode c in n.ChildNodes)
      {
         if (c.NodeType != XmlNodeType.Element || c.LocalName != "link") continue;
         XmlAttribute href = c.Attributes["href"];
         if (href == null)
         {
            if (c.InnerText.Trim() != "") return c.InnerText.Trim();
            continue;
         }
         XmlAttribute rel = c.Attributes["rel"];
         if (rel == null || rel.Value == "alternate") return href.Value.Trim();
         if (other == null) other = href.Value.Trim();
      }
      string guid = Text(n, "guid");
      if (guid.StartsWith("http")) return guid;
      return other ?? "";
   }

   //+---------------------------------------------------------------+
   //| Text: tags out, entities decoded, paragraphs kept              |
   //+---------------------------------------------------------------+
   public static string Clean(string s)
   {
      if (string.IsNullOrEmpty(s)) return "";
      s = Regex.Replace(s, @"<(script|style)[^>]*>[\s\S]*?</\1>", " ", RegexOptions.IgnoreCase);
      s = Regex.Replace(s, @"<br\s*/?>|</p>|</div>|</li>|</h[1-6]>", "\n", RegexOptions.IgnoreCase);
      s = Regex.Replace(s, @"<[^>]+>", " ");
      s = WebUtility.HtmlDecode(s);
      s = Regex.Replace(s, @"[ \t\xA0]+", " ");
      s = Regex.Replace(s, @" *\r?\n[ \r\n]*", "\n");
      return s.Trim();
   }

   public static string OneLine(string s)
   {
      return Regex.Replace(s ?? "", @"\s+", " ").Trim();
   }

   public static string Key(string title)
   {
      StringBuilder sb = new StringBuilder(title.Length);
      foreach (char c in title.ToLowerInvariant())
         if (char.IsLetterOrDigit(c)) sb.Append(c);
      return sb.ToString();
   }

   //+---------------------------------------------------------------+
   //| Dates: RFC 822 (Sun, 29 Nov 2026 20:17:47 GMT / -0600 / EST,   |
   //| seconds optional) and ISO 8601; no zone = UTC                  |
   //+---------------------------------------------------------------+
   static readonly string[] Months = { "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec" };
   static readonly Regex Rfc = new Regex(@"(\d{1,2})\s+([A-Za-z]{3})[A-Za-z]*\.?\s+(\d{2,4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([A-Za-z]+|[+-]\d{2}:?\d{2})?", RegexOptions.CultureInvariant);

   public static bool ParseDate(string s, out DateTime utc)
   {
      utc = DateTime.MinValue;
      if (string.IsNullOrEmpty(s)) return false;
      s = s.Trim();
      Match m = Rfc.Match(s);
      if (m.Success)
      {
         int mon = Array.IndexOf(Months, m.Groups[2].Value.ToLowerInvariant()) + 1;
         if (mon > 0)
         {
            int day = int.Parse(m.Groups[1].Value), year = int.Parse(m.Groups[3].Value);
            if (year < 100) year += 2000;
            int hh = int.Parse(m.Groups[4].Value), mm = int.Parse(m.Groups[5].Value);
            int ss = m.Groups[6].Success ? int.Parse(m.Groups[6].Value) : 0;
            try
            {
               DateTime t = new DateTime(year, mon, day, hh, mm, ss, DateTimeKind.Utc);
               utc = t.AddMinutes(-ZoneMinutes(m.Groups[7].Value));
               return true;
            }
            catch (ArgumentOutOfRangeException) { return false; }
         }
      }
      DateTimeOffset dto;
      if (DateTimeOffset.TryParse(s, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out dto))
      {
         utc = dto.UtcDateTime;
         return true;
      }
      return false;
   }

   static int ZoneMinutes(string z)
   {
      if (string.IsNullOrEmpty(z)) return 0;
      if (z[0] == '+' || z[0] == '-')
      {
         string d = z.Substring(1).Replace(":", "");
         int v = int.Parse(d.Substring(0, 2)) * 60 + int.Parse(d.Substring(2, 2));
         return z[0] == '-' ? -v : v;
      }
      switch (z.ToUpperInvariant())
      {
         case "EST": return -300;
         case "EDT": return -240;
         case "CST": return -360;
         case "CDT": return -300;
         case "MST": return -420;
         case "MDT": return -360;
         case "PST": return -480;
         case "PDT": return -420;
         case "BST": return 60;
         case "CET": return 60;
         case "CEST": return 120;
         case "JST": return 540;
         case "AEST": return 600;
         case "AEDT": return 660;
         case "NZST": return 720;
         case "NZDT": return 780;
         default: return 0;   // GMT, UT, UTC, Z and anything unknown
      }
   }
}
