// ForexFactory's week calendar (nfs.faireconomy.media/ff_calendar_thisweek.json):
// [{"title":..,"country":"USD","date":"2026-11-29T05:15:00-05:00","impact":"High","forecast":..,"previous":..}]
// C# 5 only (see Program.cs).
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using System.Web.Script.Serialization;

class CalEvent
{
   public DateTime Time;                                   // UTC
   public string Currency, Impact, Title, Forecast, Previous;
   public string Key { get { return Time.Ticks + "|" + Currency + "|" + Title; } }
}

static class Calendar
{
   public static List<CalEvent> Parse(byte[] data)
   {
      JavaScriptSerializer js = new JavaScriptSerializer();
      js.MaxJsonLength = 16 * 1024 * 1024;
      object[] arr = js.DeserializeObject(Encoding.UTF8.GetString(data)) as object[];
      if (arr == null) throw new FormatException("not a list of events");
      List<CalEvent> list = new List<CalEvent>();
      foreach (object o in arr)
      {
         Dictionary<string, object> d = o as Dictionary<string, object>;
         if (d == null) continue;
         DateTimeOffset t;
         if (!DateTimeOffset.TryParse(Str(d, "date"), CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out t)) continue;
         CalEvent e = new CalEvent();
         e.Time = t.UtcDateTime;
         e.Title = Str(d, "title");
         e.Currency = Str(d, "country");
         e.Impact = Str(d, "impact");
         e.Forecast = Str(d, "forecast");
         e.Previous = Str(d, "previous");
         list.Add(e);
      }
      list.Sort(delegate(CalEvent a, CalEvent b) { return a.Time.CompareTo(b.Time); });
      return list;
   }

   static string Str(Dictionary<string, object> d, string k)
   {
      object v;
      if (!d.TryGetValue(k, out v) || v == null) return "";
      return Convert.ToString(v, CultureInfo.InvariantCulture).Trim();
   }
}
