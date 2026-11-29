// NewsDesk's window: Headlines, Calendar and Sources tabs, a status line, a tray icon.
// Everything here runs on the UI thread; only FeedReader.Fetch runs on pool threads.
// C# 5 only (see Program.cs).
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Media;
using System.Text;
using System.Threading;
using System.Windows.Forms;

class FastListView : ListView
{
   public FastListView()
   {
      DoubleBuffered = true;
      View = View.Details;
      FullRowSelect = true;
      HideSelection = false;
      MultiSelect = false;
      HeaderStyle = ColumnHeaderStyle.Nonclickable;
      Dock = DockStyle.Fill;
   }
}

class MainForm : Form
{
   const int KeepDays = 7;            // headlines older than this are dropped
   const int MaxItems = 5000;
   const int MaxShown = 2000;         // rows in the Headlines list
   const int FreshMinutes = 30;       // a headline this young, not seen before, is new (bold)
   const int WarnMinutes = 5;         // calendar warning before a high-impact event
   const string Dot = " \u00B7 ";
   static readonly CultureInfo Inv = CultureInfo.InvariantCulture;
   static readonly Color Red = Color.FromArgb(190, 0, 0);
   static readonly Color Blue = Color.FromArgb(0, 70, 160);
   static readonly Color Orange = Color.FromArgb(200, 100, 0);
   static readonly Color Olive = Color.FromArgb(120, 110, 0);

   readonly float k;                  // screen DPI / 96
   readonly Settings set;
   List<FeedState> feeds = new List<FeedState>();
   readonly Dictionary<string, FeedDef> feedByName = new Dictionary<string, FeedDef>(StringComparer.OrdinalIgnoreCase);
   TagSet tagSet = new TagSet();
   readonly List<NewsItem> items = new List<NewsItem>();                  // newest first
   readonly Dictionary<string, NewsItem> byKey = new Dictionary<string, NewsItem>();
   List<CalEvent> cal = new List<CalEvent>();
   readonly HashSet<string> warned = new HashSet<string>();
   readonly HashSet<string> hiddenKinds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
   List<string> problems = new List<string>();
   DateTime lastSound = DateTime.MinValue, lastSave = DateTime.UtcNow, lastCalTick = DateTime.MinValue;
   DateTime today = DateTime.Today;
   NewsItem balloonItem;
   bool loading = true, closing;

   readonly TabControl tabs = new TabControl();
   TabPage tabNews, tabCal, tabSrc;
   readonly TextBox search = new TextBox();
   readonly ComboBox market = new ComboBox(), soundMode = new ComboBox(), calCcy = new ComboBox();
   readonly CheckBox important = new CheckBox(), popups = new CheckBox();
   readonly CheckBox calHigh = new CheckBox(), calMed = new CheckBox(), calLow = new CheckBox(), calPast = new CheckBox(), calWarn = new CheckBox();
   FlowLayoutPanel kindBar;
   readonly FastListView list = new FastListView(), calList = new FastListView(), srcList = new FastListView();
   readonly SplitContainer split = new SplitContainer();
   readonly RichTextBox detail = new RichTextBox();
   readonly LinkLabel open = new LinkLabel();
   readonly Label srcNote = new Label();
   readonly StatusStrip status = new StatusStrip();
   readonly ToolStripStatusLabel stLeft = new ToolStripStatusLabel(), stRight = new ToolStripStatusLabel();
   readonly NotifyIcon tray = new NotifyIcon();
   readonly System.Windows.Forms.Timer tick = new System.Windows.Forms.Timer();
   readonly System.Windows.Forms.Timer searchWait = new System.Windows.Forms.Timer();
   readonly Font fBold, fTitle, fMeta, fBody;

   readonly string shots;             // --shot folder (testing), or null

   public MainForm(string shots, bool minimized)
   {
      this.shots = shots;
      Text = "NewsDesk";
      Font = new Font("Segoe UI", 9f);
      AutoScaleMode = AutoScaleMode.None;
      // the screen's DPI (the form's own CreateGraphics would make its window too early)
      using (Graphics g = Graphics.FromHwnd(IntPtr.Zero)) k = g.DpiX / 96f;
      KeyPreview = true;
      Icon = AppIcon(S(32));
      fBold = new Font(Font, FontStyle.Bold);
      fTitle = new Font("Segoe UI", 12f, FontStyle.Bold);
      fMeta = new Font("Segoe UI", 9f);
      fBody = new Font("Segoe UI", 10f);

      Config.EnsureFiles();
      set = Settings.Load();

      BuildNewsTab();
      BuildCalTab();
      BuildSrcTab();
      tabs.Dock = DockStyle.Fill;
      tabs.TabPages.Add(tabNews);
      tabs.TabPages.Add(tabCal);
      tabs.TabPages.Add(tabSrc);
      stLeft.Spring = true;
      stLeft.TextAlign = ContentAlignment.MiddleLeft;
      stLeft.Click += delegate { tabs.SelectedTab = tabSrc; };
      stRight.Click += delegate { tabs.SelectedTab = tabCal; };
      status.Items.Add(stLeft);
      status.Items.Add(stRight);
      status.SizingGrip = true;
      Controls.Add(tabs);
      Controls.Add(status);

      tray.Icon = AppIcon(SystemInformation.SmallIconSize.Width);
      tray.Text = "NewsDesk";
      tray.Visible = true;
      tray.DoubleClick += delegate { ShowWindow(); };
      tray.BalloonTipClicked += delegate
      {
         ShowWindow();
         if (balloonItem != null) SelectItem(balloonItem);
      };
      ContextMenu menu = new ContextMenu();
      menu.MenuItems.Add("Show NewsDesk", delegate { ShowWindow(); });
      menu.MenuItems.Add("Check all feeds now", delegate { CheckAllNow(); });
      menu.MenuItems.Add("-");
      menu.MenuItems.Add("Exit", delegate { Close(); });
      tray.ContextMenu = menu;

      PlaceWindow();
      if (minimized) WindowState = FormWindowState.Minimized;
      hiddenKinds.UnionWith(Config.SplitList(set.Get("kinds_off", "")));
      LoadConfig();
      LoadItems();
      LoadCalendarCache();
      ApplySettings();
      loading = false;
      RebuildList();
      RebuildCal();
      RebuildSources();
      UpdateStatus();

      tick.Interval = 1000;
      tick.Tick += delegate { OnTick(); };
      tick.Start();
      searchWait.Interval = 300;
      searchWait.Tick += delegate { searchWait.Stop(); RebuildList(); };
      Shown += delegate { RestoreSplit(); };
      FormClosing += delegate { OnClosing(); };
      KeyDown += OnKey;
      if (shots != null)
      {
         System.Windows.Forms.Timer shot = new System.Windows.Forms.Timer();
         shot.Interval = 25000;
         shot.Tick += delegate { shot.Stop(); TakeShots(); };
         shot.Start();
      }
   }

   // --shot: each tab as it is on screen, then close
   void TakeShots()
   {
      if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
      TopMost = true;
      Activate();
      for (int i = 0; i < tabs.TabPages.Count; i++)
      {
         tabs.SelectedIndex = i;
         if (i == 0 && list.Items.Count > 0)
         {
            list.Items[0].Selected = true;
            list.Focus();
         }
         Application.DoEvents();
         Thread.Sleep(500);
         Application.DoEvents();
         using (Bitmap b = new Bitmap(Width, Height))
         {
            using (Graphics g = Graphics.FromImage(b)) g.CopyFromScreen(Location, Point.Empty, Size);
            b.Save(Path.Combine(shots, "shot_" + i + ".png"), System.Drawing.Imaging.ImageFormat.Png);
         }
      }
      Close();
   }

   int S(int px) { return (int)Math.Round(px * k); }

   //+---------------------------------------------------------------+
   //| Layout                                                         |
   //+---------------------------------------------------------------+
   TableLayoutPanel Table(int rows)
   {
      TableLayoutPanel t = new TableLayoutPanel();
      t.Dock = DockStyle.Fill;
      t.ColumnCount = 1;
      t.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
      t.RowCount = rows;
      for (int i = 0; i < rows - 1; i++) t.RowStyles.Add(new RowStyle(SizeType.AutoSize));
      t.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
      return t;
   }

   FlowLayoutPanel Flow()
   {
      FlowLayoutPanel f = new FlowLayoutPanel();
      f.AutoSize = true;
      f.AutoSizeMode = AutoSizeMode.GrowAndShrink;
      f.Dock = DockStyle.Fill;
      f.WrapContents = true;
      f.Padding = new Padding(S(2), S(4), S(2), S(2));
      return f;
   }

   Label Lbl(string text)
   {
      Label l = new Label();
      l.Text = text;
      l.AutoSize = true;
      l.Margin = new Padding(S(6), S(7), S(2), 0);
      return l;
   }

   CheckBox Box(CheckBox c, string text)
   {
      c.Text = text;
      c.AutoSize = true;
      c.Margin = new Padding(S(8), S(5), S(2), 0);
      return c;
   }

   Button Btn(string text, EventHandler click)
   {
      Button b = new Button();
      b.Text = text;
      b.AutoSize = true;
      b.AutoSizeMode = AutoSizeMode.GrowAndShrink;
      b.Padding = new Padding(S(4), 0, S(4), 0);
      b.Margin = new Padding(S(6), S(2), 0, S(2));
      b.Click += click;
      return b;
   }

   void Columns(ListView lv, params object[] nameWidth)
   {
      for (int i = 0; i + 1 < nameWidth.Length; i += 2)
         lv.Columns.Add((string)nameWidth[i], S((int)nameWidth[i + 1]));
   }

   void BuildNewsTab()
   {
      tabNews = new TabPage("Headlines");
      TableLayoutPanel t = Table(3);

      FlowLayoutPanel bar = Flow();
      bar.Controls.Add(Lbl("Search"));
      search.Width = S(180);
      search.Margin = new Padding(S(2), S(3), S(2), 0);
      bar.Controls.Add(search);
      bar.Controls.Add(Lbl("Market"));
      market.DropDownStyle = ComboBoxStyle.DropDownList;
      market.Width = S(110);
      market.Margin = new Padding(S(2), S(3), S(2), 0);
      bar.Controls.Add(market);
      bar.Controls.Add(Box(important, "Important only"));
      bar.Controls.Add(Lbl("Sound"));
      soundMode.DropDownStyle = ComboBoxStyle.DropDownList;
      soundMode.Items.AddRange(new object[] { "Important", "Every new headline", "Off" });
      soundMode.Width = S(140);
      soundMode.Margin = new Padding(S(2), S(3), S(2), 0);
      bar.Controls.Add(soundMode);
      bar.Controls.Add(Box(popups, "Pop-ups for important"));
      bar.Controls.Add(Btn("Mark all read", delegate { MarkAllRead(); }));
      t.Controls.Add(bar, 0, 0);

      kindBar = Flow();
      kindBar.Padding = new Padding(S(2), 0, S(2), S(4));
      t.Controls.Add(kindBar, 0, 1);

      Columns(list, "Time", 78, "Source", 130, "Tags", 120, "Headline", 600);
      list.SelectedIndexChanged += delegate { ShowDetail(Selected()); };
      list.DoubleClick += delegate { OpenLink(Selected()); };
      list.KeyDown += delegate(object s, KeyEventArgs e)
      {
         if (e.KeyCode == Keys.Enter) { OpenLink(Selected()); e.Handled = true; }
      };
      list.Resize += delegate { FitLastColumn(list); };

      detail.Dock = DockStyle.Fill;
      detail.ReadOnly = true;
      detail.BorderStyle = BorderStyle.None;
      detail.BackColor = SystemColors.Window;
      detail.DetectUrls = false;
      detail.Font = fBody;
      open.Dock = DockStyle.Top;
      open.AutoSize = false;
      open.Height = S(24);
      open.TextAlign = ContentAlignment.MiddleLeft;
      open.Padding = new Padding(S(2), 0, 0, 0);
      open.Visible = false;
      open.LinkClicked += delegate { OpenLink(Selected()); };
      Panel box = new Panel();
      box.Dock = DockStyle.Fill;
      box.Padding = new Padding(S(6), S(2), S(6), S(4));
      box.BackColor = SystemColors.Window;
      box.Controls.Add(detail);
      box.Controls.Add(open);

      split.Dock = DockStyle.Fill;
      split.Orientation = Orientation.Horizontal;
      split.SplitterWidth = S(6);
      split.Panel1.Controls.Add(list);
      split.Panel2.Controls.Add(box);
      t.Controls.Add(split, 0, 2);
      tabNews.Controls.Add(t);

      search.TextChanged += delegate { if (!loading) { searchWait.Stop(); searchWait.Start(); } };
      search.KeyDown += delegate(object s, KeyEventArgs e)
      {
         if (e.KeyCode == Keys.Escape) { search.Text = ""; e.Handled = true; e.SuppressKeyPress = true; }
      };
      market.SelectedIndexChanged += delegate { if (!loading) RebuildList(); };
      important.CheckedChanged += delegate { if (!loading) RebuildList(); };
   }

   void BuildCalTab()
   {
      tabCal = new TabPage("Calendar");
      TableLayoutPanel t = Table(2);
      FlowLayoutPanel bar = Flow();
      bar.Controls.Add(Lbl("Impact"));
      bar.Controls.Add(Box(calHigh, "High"));
      bar.Controls.Add(Box(calMed, "Medium"));
      bar.Controls.Add(Box(calLow, "Low and holidays"));
      bar.Controls.Add(Lbl("Currency"));
      calCcy.DropDownStyle = ComboBoxStyle.DropDownList;
      calCcy.Width = S(110);
      calCcy.Margin = new Padding(S(2), S(3), S(2), 0);
      bar.Controls.Add(calCcy);
      bar.Controls.Add(Box(calPast, "Past events"));
      bar.Controls.Add(Box(calWarn, "Warn " + WarnMinutes + " min before high impact"));
      t.Controls.Add(bar, 0, 0);
      Columns(calList, "Day", 70, "Time", 56, "When", 90, "Cur", 50, "Impact", 70, "Event", 330, "Forecast", 80, "Previous", 80);
      t.Controls.Add(calList, 0, 1);
      tabCal.Controls.Add(t);
      EventHandler re = delegate { if (!loading) RebuildCal(); };
      calHigh.CheckedChanged += re;
      calMed.CheckedChanged += re;
      calLow.CheckedChanged += re;
      calPast.CheckedChanged += re;
      calCcy.SelectedIndexChanged += re;
   }

   void BuildSrcTab()
   {
      tabSrc = new TabPage("Sources");
      TableLayoutPanel t = Table(3);
      FlowLayoutPanel bar = Flow();
      bar.Controls.Add(Btn("Check all now (F5)", delegate { CheckAllNow(); }));
      bar.Controls.Add(Btn("Edit feeds", delegate { Notepad(Config.FeedsFile); }));
      bar.Controls.Add(Btn("Edit tags", delegate { Notepad(Config.TagsFile); }));
      bar.Controls.Add(Btn("Reload feeds and tags", delegate { ReloadConfig(); }));
      bar.Controls.Add(Btn("Restore defaults", delegate { RestoreDefaults(); }));
      bar.Controls.Add(Btn("Open data folder", delegate { Shell("explorer.exe", "\"" + Config.Dir + "\""); }));
      t.Controls.Add(bar, 0, 0);
      srcNote.AutoSize = true;
      srcNote.ForeColor = Red;
      srcNote.Margin = new Padding(S(6), S(2), S(6), S(4));
      srcNote.Visible = false;
      t.Controls.Add(srcNote, 0, 1);
      Columns(srcList, "Feed", 160, "Kind", 100, "Every", 60, "Status", 320, "Items", 50, "Newest", 90, "Checked", 70, "Address", 400);
      t.Controls.Add(srcList, 0, 2);
      tabSrc.Controls.Add(t);
   }

   void FitLastColumn(ListView lv)
   {
      if (lv.Columns.Count == 0) return;
      int used = 0;
      for (int i = 0; i < lv.Columns.Count - 1; i++) used += lv.Columns[i].Width;
      int w = lv.ClientSize.Width - used - 2;
      lv.Columns[lv.Columns.Count - 1].Width = Math.Max(S(200), w);
   }

   void PlaceWindow()
   {
      StartPosition = FormStartPosition.Manual;
      MinimumSize = new Size(S(640), S(420));
      Rectangle work = Screen.PrimaryScreen.WorkingArea;
      Rectangle saved = ParseRect(set.Get("window", ""));
      bool onScreen = false;
      foreach (Screen sc in Screen.AllScreens)
         if (sc.WorkingArea.IntersectsWith(saved)) onScreen = true;
      if (onScreen && saved.Width >= MinimumSize.Width && saved.Height >= MinimumSize.Height) Bounds = saved;
      else
      {
         Size = new Size(Math.Min(S(1150), work.Width), Math.Min(S(760), work.Height));
         Location = new Point(work.X + (work.Width - Width) / 2, work.Y + (work.Height - Height) / 2);
      }
      if (set.GetBool("maximized", false)) WindowState = FormWindowState.Maximized;
   }

   void RestoreSplit()
   {
      int h = split.Height;
      int d = set.GetInt("split", 0);
      if (d < S(100) || d > h - S(80)) d = (int)(h * 0.62);
      try { split.SplitterDistance = d; } catch (InvalidOperationException) { }
      FitLastColumn(list);
      FitLastColumn(calList);
   }

   static Rectangle ParseRect(string s)
   {
      string[] p = s.Split(',');
      int x, y, w, h;
      if (p.Length == 4 && int.TryParse(p[0], out x) && int.TryParse(p[1], out y) && int.TryParse(p[2], out w) && int.TryParse(p[3], out h))
         return new Rectangle(x, y, w, h);
      return Rectangle.Empty;
   }

   // the icon build.ps1 drew (embedded as NewsDesk.ico), at the size asked for
   static Icon AppIcon(int size)
   {
      try
      {
         using (Stream s = System.Reflection.Assembly.GetExecutingAssembly().GetManifestResourceStream("NewsDesk.ico"))
            if (s != null) return new Icon(s, new Size(size, size));
      }
      catch (Exception) { }
      return MakeIcon(size);
   }

   static Icon MakeIcon(int size)
   {
      using (Bitmap b = new Bitmap(size, size))
      {
         using (Graphics g = Graphics.FromImage(b))
         {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
            g.Clear(Color.Transparent);
            float r = size / 4.5f;
            using (GraphicsPath p = new GraphicsPath())
            {
               p.AddArc(0, 0, r * 2, r * 2, 180, 90);
               p.AddArc(size - 1 - r * 2, 0, r * 2, r * 2, 270, 90);
               p.AddArc(size - 1 - r * 2, size - 1 - r * 2, r * 2, r * 2, 0, 90);
               p.AddArc(0, size - 1 - r * 2, r * 2, r * 2, 90, 90);
               p.CloseFigure();
               using (Brush bg = new SolidBrush(Color.FromArgb(20, 90, 170))) g.FillPath(bg, p);
            }
            using (Font f = new Font("Segoe UI", size * 0.62f, FontStyle.Bold, GraphicsUnit.Pixel))
            using (StringFormat sf = new StringFormat())
            {
               sf.Alignment = StringAlignment.Center;
               sf.LineAlignment = StringAlignment.Center;
               g.DrawString("N", f, Brushes.White, new RectangleF(0, size * 0.03f, size, size), sf);
            }
         }
         return Icon.FromHandle(b.GetHicon());
      }
   }

   //+---------------------------------------------------------------+
   //| Settings                                                       |
   //+---------------------------------------------------------------+
   void ApplySettings()
   {
      SelectText(market, set.Get("market", ""), 0);
      important.Checked = set.GetBool("important", false);
      soundMode.SelectedIndex = Math.Max(0, Math.Min(2, set.GetInt("sound", 0)));
      popups.Checked = set.GetBool("popups", true);
      calHigh.Checked = set.GetBool("cal_high", true);
      calMed.Checked = set.GetBool("cal_medium", true);
      calLow.Checked = set.GetBool("cal_low", false);
      calPast.Checked = set.GetBool("cal_past", false);
      calWarn.Checked = set.GetBool("cal_warn", true);
      SelectText(calCcy, set.Get("cal_ccy", ""), 0);
      int tab = set.GetInt("tab", 0);
      if (tab >= 0 && tab < tabs.TabPages.Count) tabs.SelectedIndex = tab;
   }

   void SaveSettings()
   {
      Rectangle b = WindowState == FormWindowState.Normal ? Bounds : RestoreBounds;
      set.Set("window", b.X + "," + b.Y + "," + b.Width + "," + b.Height);
      set.Set("maximized", WindowState == FormWindowState.Maximized);
      set.Set("split", split.SplitterDistance);
      set.Set("market", market.SelectedIndex > 0 ? (string)market.SelectedItem : "");
      set.Set("important", important.Checked);
      set.Set("sound", soundMode.SelectedIndex);
      set.Set("popups", popups.Checked);
      set.Set("kinds_off", string.Join(",", hiddenKinds));
      set.Set("cal_high", calHigh.Checked);
      set.Set("cal_medium", calMed.Checked);
      set.Set("cal_low", calLow.Checked);
      set.Set("cal_past", calPast.Checked);
      set.Set("cal_warn", calWarn.Checked);
      set.Set("cal_ccy", calCcy.SelectedIndex > 0 ? (string)calCcy.SelectedItem : "");
      set.Set("tab", tabs.SelectedIndex);
      set.Save();
   }

   static void SelectText(ComboBox c, string text, int fallback)
   {
      int i = text == "" ? -1 : c.Items.IndexOf(text);
      if (i < 0) i = c.Items.Count > fallback ? fallback : -1;
      c.SelectedIndex = i;
   }

   //+---------------------------------------------------------------+
   //| feeds.txt and tags.txt                                         |
   //+---------------------------------------------------------------+
   void LoadConfig()
   {
      problems = new List<string>();
      List<FeedDef> defs;
      TagSet tg;
      try
      {
         defs = Config.LoadFeeds(problems);
         tg = Config.LoadTags(problems);
      }
      catch (IOException ex)
      {
         problems.Add(ex.Message);
         return;
      }
      // feeds that did not change keep their state (ETag, next check)
      Dictionary<string, FeedState> old = new Dictionary<string, FeedState>();
      foreach (FeedState st in feeds) old[st.Def.Name + "|" + st.Def.Url] = st;
      List<FeedState> now = new List<FeedState>();
      feedByName.Clear();
      foreach (FeedDef d in defs)
      {
         FeedState st;
         if (!old.TryGetValue(d.Name + "|" + d.Url, out st)) st = new FeedState();
         st.Def = d;
         now.Add(st);
         feedByName[d.Name] = d;
      }
      feeds = now;
      tagSet = tg;
      foreach (NewsItem it in items) Refresh(it);
      BuildKindBoxes();
      BuildMarketList();
      srcNote.Text = string.Join("\n", problems);
      srcNote.Visible = problems.Count > 0;
   }

   void ReloadConfig()
   {
      loading = true;
      LoadConfig();
      loading = false;
      RebuildList();
      RebuildSources();
      UpdateStatus();
   }

   void RestoreDefaults()
   {
      if (MessageBox.Show(this, "Replace feeds.txt and tags.txt with NewsDesk's own lists?\n\nYour edits to them will be lost.",
            "NewsDesk", MessageBoxButtons.OKCancel, MessageBoxIcon.Warning) != DialogResult.OK) return;
      Config.WriteDefault("feeds.txt", Config.FeedsFile);
      Config.WriteDefault("tags.txt", Config.TagsFile);
      ReloadConfig();
   }

   void BuildKindBoxes()
   {
      kindBar.SuspendLayout();
      kindBar.Controls.Clear();
      kindBar.Controls.Add(Lbl("Show"));
      List<string> kinds = new List<string>();
      foreach (string kd in Config.Kinds)
         if (feeds.Any(f => f.Def.Kind == kd)) kinds.Add(kd);
      foreach (FeedState f in feeds)
         if (f.Def.Kind != "Calendar" && !kinds.Contains(f.Def.Kind)) kinds.Add(f.Def.Kind);
      foreach (string kd in kinds)
      {
         CheckBox c = Box(new CheckBox(), Config.KindLabel(kd));
         c.Tag = kd;
         c.Checked = !hiddenKinds.Contains(kd);
         c.CheckedChanged += delegate(object s, EventArgs e)
         {
            CheckBox cb = (CheckBox)s;
            if (cb.Checked) hiddenKinds.Remove((string)cb.Tag);
            else hiddenKinds.Add((string)cb.Tag);
            if (!loading) RebuildList();
         };
         kindBar.Controls.Add(c);
      }
      kindBar.ResumeLayout();
   }

   void BuildMarketList()
   {
      string cur = market.SelectedIndex > 0 ? (string)market.SelectedItem : set.Get("market", "");
      market.Items.Clear();
      market.Items.Add("All markets");
      foreach (string t in tagSet.Order) market.Items.Add(t);
      SelectText(market, cur, 0);
   }

   void Refresh(NewsItem it)
   {
      FeedDef d;
      string[] extra = null;
      if (feedByName.TryGetValue(it.Feed, out d))
      {
         extra = d.Tags;
         it.Kind = d.Kind;
      }
      bool imp;
      it.Tags = tagSet.Apply(it.Title, extra, out imp);
      it.Important = imp;
      it.Hidden = tagSet.Hidden(it.Title);
      if (it.Hidden) it.Unread = false;
   }

   //+---------------------------------------------------------------+
   //| Polling                                                        |
   //+---------------------------------------------------------------+
   void OnTick()
   {
      DateTime now = DateTime.UtcNow;
      foreach (FeedState st in feeds)
         if (!st.Busy && now >= st.NextDue) StartFetch(st);
      if ((now - lastCalTick).TotalSeconds >= 15)
      {
         lastCalTick = now;
         UpdateCalTimes(now);
         CheckWarn(now);
      }
      if (DateTime.Today != today)
      {
         today = DateTime.Today;
         RebuildList();
         RebuildCal();
      }
      if ((now - lastSave).TotalMinutes >= 10)
      {
         lastSave = now;
         SaveItems();
      }
      UpdateStatus();
   }

   void StartFetch(FeedState st)
   {
      st.Busy = true;
      st.Status = "checking...";
      UpdateSourceRow(st);
      ThreadPool.QueueUserWorkItem(delegate
      {
         FetchResult r = FeedReader.Fetch(st);
         try { BeginInvoke(new Action(delegate { Apply(st, r); })); }
         catch (InvalidOperationException) { }   // the window has closed
      });
   }

   void CheckAllNow()
   {
      DateTime now = DateTime.UtcNow;
      foreach (FeedState st in feeds)
      {
         if (st.Busy) continue;
         // the calendar asks for few reads: at most once in 15 minutes
         if (st.Def.Kind == "Calendar" && (now - st.LastCheck).TotalMinutes < 15) continue;
         st.NextDue = now;
      }
      OnTick();
   }

   void Apply(FeedState st, FetchResult r)
   {
      if (closing) return;
      st.Busy = false;
      DateTime now = DateTime.UtcNow;
      st.LastCheck = now;
      if (!feeds.Contains(st)) return;   // removed by a reload while it was being read
      if (r.Error != null)
      {
         st.Fails++;
         st.Status = r.Error;
         // 2 min or the feed's own interval, up to 15 min, times the failures in a row; at most an hour
         int wait = Math.Min(3600, Math.Min(Math.Max(st.Def.Every, 120), 900) * Math.Min(st.Fails, 5));
         if (r.RetryAfter > wait) wait = Math.Min(r.RetryAfter, 3600);
         st.NextDue = now.AddSeconds(wait);
         UpdateSourceRow(st);
         return;
      }
      st.Fails = 0;
      st.NextDue = now.AddSeconds(st.Def.Every);
      if (r.ETag != null) st.ETag = r.ETag;
      if (r.LastModified != null) st.LastModified = r.LastModified;
      if (r.NotModified)
      {
         st.Status = "OK, no change";
         st.FirstDone = true;
         UpdateSourceRow(st);
         return;
      }
      if (r.Events != null)
      {
         cal = r.Events;
         st.Count = cal.Count;
         st.Status = "OK";
         st.FirstDone = true;
         try { File.WriteAllBytes(Config.CalendarFile, r.Data); }
         catch (IOException) { }
         BuildCcyList();
         RebuildCal();
         UpdateSourceRow(st);
         return;
      }
      int added = 0;
      List<NewsItem> alerts = new List<NewsItem>();
      foreach (RawItem x in r.Items)
      {
         if (x.HasTime && x.Time > st.Newest) st.Newest = x.Time;
         NewsItem it = Merge(x, st, now);
         if (it == null) continue;
         added++;
         if (it.Unread && st.FirstDone && Passes(it)) alerts.Add(it);
      }
      st.Count = r.Items.Count;
      st.Status = added > 0 && st.FirstDone ? "OK, " + added + " new" : "OK";
      st.FirstDone = true;
      Alert(alerts);
      UpdateSourceRow(st);
   }

   NewsItem Merge(RawItem x, FeedState st, DateTime now)
   {
      string key = FeedReader.Key(x.Title);
      if (key.Length < 6) return null;
      NewsItem it;
      if (byKey.TryGetValue(key, out it))
      {
         // the same headline from another feed (Investing.com repeats Reuters, for one)
         if (!string.Equals(it.Feed, st.Def.Name, StringComparison.OrdinalIgnoreCase) && !it.Also.Contains(st.Def.Name))
         {
            it.Also.Add(st.Def.Name);
            if (Selected() == it) ShowDetail(it);
         }
         return null;
      }
      DateTime t = x.HasTime ? x.Time : now;
      // Google News gives some stories a date without a time (00:00 UTC): after the
      // first read, one that turns up now is new now
      if (x.HasTime && st.Def.ViaGoogle && st.FirstDone && t.TimeOfDay == TimeSpan.Zero) t = now;
      if (t > now) t = now;
      if (t < now.AddDays(-KeepDays)) return null;
      it = new NewsItem();
      it.Key = key;
      it.Time = t;
      it.Seen = now;
      it.Feed = st.Def.Name;
      it.Kind = st.Def.Kind;
      it.Source = x.Source ?? st.Def.Name;
      it.Title = x.Title;
      it.Summary = x.Summary ?? "";
      it.Link = x.Link ?? "";
      it.Unread = (now - t).TotalMinutes <= FreshMinutes;
      Refresh(it);
      byKey[key] = it;
      int pos = InsertPos(it.Time);
      items.Insert(pos, it);
      if (Passes(it)) InsertRow(it);
      return it;
   }

   int InsertPos(DateTime t)
   {
      int lo = 0, hi = items.Count;
      while (lo < hi)
      {
         int mid = (lo + hi) / 2;
         if (items[mid].Time >= t) lo = mid + 1;
         else hi = mid;
      }
      return lo;
   }

   void Alert(List<NewsItem> alerts)
   {
      if (alerts.Count == 0) return;
      List<NewsItem> imp = alerts.Where(a => a.Important).ToList();
      DateTime now = DateTime.UtcNow;
      int mode = soundMode.SelectedIndex;   // 0 important, 1 every headline, 2 off
      if ((mode == 1 || (mode == 0 && imp.Count > 0)) && (now - lastSound).TotalSeconds >= 3)
      {
         if (imp.Count > 0) SystemSounds.Exclamation.Play();
         else SystemSounds.Asterisk.Play();
         lastSound = now;
      }
      if (popups.Checked && imp.Count > 0)
      {
         balloonItem = imp[0];
         string title = imp[0].Source + (imp[0].Tags.Length > 0 ? Dot + string.Join(" ", imp[0].Tags) : "");
         string text = imp[0].Title + (imp.Count > 1 ? "  (+" + (imp.Count - 1) + " more)" : "");
         tray.ShowBalloonTip(10000, Trunc(title, 60), Trunc(text, 250), ToolTipIcon.Info);
      }
   }

   static string Trunc(string s, int n)
   {
      return s.Length <= n ? s : s.Substring(0, n - 3) + "...";
   }

   //+---------------------------------------------------------------+
   //| Headlines list                                                 |
   //+---------------------------------------------------------------+
   bool Passes(NewsItem it)
   {
      if (it.Hidden || hiddenKinds.Contains(it.Kind)) return false;
      if (important.Checked && !it.Important) return false;
      if (market.SelectedIndex > 0 && Array.IndexOf(it.Tags, (string)market.SelectedItem) < 0) return false;
      string q = search.Text.Trim();
      if (q != "")
         foreach (string w in q.Split(new char[] { ' ' }, StringSplitOptions.RemoveEmptyEntries))
            if (it.Title.IndexOf(w, StringComparison.OrdinalIgnoreCase) < 0
               && it.Summary.IndexOf(w, StringComparison.OrdinalIgnoreCase) < 0
               && it.Source.IndexOf(w, StringComparison.OrdinalIgnoreCase) < 0) return false;
      return true;
   }

   ListViewItem Row(NewsItem it)
   {
      ListViewItem li = new ListViewItem(TimeText(it.Time));
      li.SubItems.Add(it.Source);
      li.SubItems.Add(string.Join(" ", it.Tags));
      li.SubItems.Add(it.Title);
      li.Tag = it;
      Style(li);
      return li;
   }

   void Style(ListViewItem li)
   {
      NewsItem it = (NewsItem)li.Tag;
      li.ForeColor = it.Important ? Red : it.Kind == "CB" ? Blue : SystemColors.WindowText;
      li.Font = it.Unread ? fBold : list.Font;
   }

   static string TimeText(DateTime utc)
   {
      DateTime t = utc.ToLocalTime();
      if (t.Date == DateTime.Today) return t.ToString("HH:mm", Inv);
      if ((DateTime.Today - t.Date).TotalDays < 7) return t.ToString("ddd HH:mm", Inv);
      return t.ToString("d MMM HH:mm", Inv);
   }

   NewsItem Selected()
   {
      return list.SelectedItems.Count > 0 ? (NewsItem)list.SelectedItems[0].Tag : null;
   }

   void RebuildList()
   {
      NewsItem sel = Selected();
      List<ListViewItem> rows = new List<ListViewItem>();
      foreach (NewsItem it in items)
      {
         if (!Passes(it)) continue;
         rows.Add(Row(it));
         if (rows.Count >= MaxShown) break;
      }
      list.BeginUpdate();
      list.Items.Clear();
      list.Items.AddRange(rows.ToArray());
      list.EndUpdate();
      if (sel != null) SelectItem(sel);
      else ShowDetail(null);
      UpdateTitle();
   }

   void InsertRow(NewsItem it)
   {
      int pos = 0;
      while (pos < list.Items.Count && ((NewsItem)list.Items[pos].Tag).Time >= it.Time) pos++;
      if (pos >= MaxShown) return;
      ListViewItem top = list.TopItem;
      bool atTop = top == null || top.Index == 0;
      list.Items.Insert(pos, Row(it));
      // reading further down: keep the rows in place
      if (!atTop && top != null && pos <= top.Index)
      {
         try { list.TopItem = top; } catch (Exception) { }
      }
      UpdateTitle();
   }

   void SelectItem(NewsItem it)
   {
      if (!Passes(it)) { RebuildList(); }
      foreach (ListViewItem li in list.Items)
         if (li.Tag == it)
         {
            li.Selected = true;
            li.Focused = true;
            li.EnsureVisible();
            return;
         }
   }

   void MarkAllRead()
   {
      foreach (NewsItem it in items) it.Unread = false;
      list.BeginUpdate();
      foreach (ListViewItem li in list.Items) Style(li);
      list.EndUpdate();
      UpdateTitle();
   }

   void UpdateTitle()
   {
      int n = 0;
      foreach (NewsItem it in items) if (it.Unread) n++;
      string t = "NewsDesk" + (n > 0 ? " (" + n + " new)" : "");
      if (Text != t) Text = t;
      tray.Text = t;
   }

   void ShowDetail(NewsItem it)
   {
      detail.Clear();
      if (it == null)
      {
         open.Visible = false;
         return;
      }
      if (it.Unread)
      {
         it.Unread = false;
         if (list.SelectedItems.Count > 0) Style(list.SelectedItems[0]);
         UpdateTitle();
      }
      DateTime now = DateTime.UtcNow;
      DateTime local = it.Time.ToLocalTime();
      Add(it.Title + "\n", fTitle, it.Important ? Red : SystemColors.WindowText);
      string meta = it.Source + (it.Source != it.Feed ? " (via " + it.Feed + ")" : "") + Dot + Config.KindLabel(it.Kind)
         + Dot + local.ToString("ddd d MMM HH:mm", Inv) + " your time (" + it.Time.ToString("HH:mm", Inv) + " UTC)" + Dot + Ago(it.Time, now);
      Add(meta + "\n", fMeta, SystemColors.GrayText);
      string tags = string.Join(", ", it.Tags);
      if (it.Important) tags += (tags == "" ? "" : ", ") + "important";
      if (tags != "") Add("Tags: " + tags + "\n", fMeta, SystemColors.GrayText);
      if (it.Also.Count > 0) Add("Also from: " + string.Join(", ", it.Also) + "\n", fMeta, SystemColors.GrayText);
      Add("\n", fBody, SystemColors.WindowText);
      Add(it.Summary != "" ? it.Summary : "This feed gives the headline only. Open the article for the story.", fBody,
         it.Summary != "" ? SystemColors.WindowText : SystemColors.GrayText);
      detail.SelectionStart = 0;
      detail.ScrollToCaret();
      Uri u;
      bool ok = Uri.TryCreate(it.Link, UriKind.Absolute, out u) && (u.Scheme == "http" || u.Scheme == "https");
      open.Visible = ok;
      if (ok) open.Text = "Open the article in your browser (" + (it.Feed == it.Source ? u.Host : it.Source + " via " + u.Host) + ")";
   }

   void Add(string s, Font f, Color c)
   {
      detail.SelectionStart = detail.TextLength;
      detail.SelectionLength = 0;
      detail.SelectionFont = f;
      detail.SelectionColor = c;
      detail.AppendText(s);
   }

   void OpenLink(NewsItem it)
   {
      if (it == null) return;
      Uri u;
      if (!Uri.TryCreate(it.Link, UriKind.Absolute, out u) || (u.Scheme != "http" && u.Scheme != "https")) return;
      Shell(u.AbsoluteUri, null);
   }

   static string Ago(DateTime t, DateTime now)
   {
      double m = (t - now).TotalMinutes;
      if (Math.Abs(m) < 1) return "now";
      string d = Span(Math.Abs(m));
      return m > 0 ? "in " + d : d + " ago";
   }

   static string Span(double minutes)
   {
      int m = (int)Math.Floor(minutes);
      if (m < 60) return m + "m";
      if (m < 48 * 60) return (m / 60) + "h " + (m % 60).ToString("00") + "m";
      return (m / 1440) + "d";
   }

   //+---------------------------------------------------------------+
   //| Calendar                                                       |
   //+---------------------------------------------------------------+
   void LoadCalendarCache()
   {
      FeedState st = feeds.FirstOrDefault(f => f.Def.Kind == "Calendar");
      if (st == null || !File.Exists(Config.CalendarFile))
      {
         BuildCcyList();
         return;
      }
      try
      {
         cal = Calendar.Parse(File.ReadAllBytes(Config.CalendarFile));
         DateTime written = File.GetLastWriteTimeUtc(Config.CalendarFile);
         // read less than an hour ago: no need to ask ForexFactory again yet
         if ((DateTime.UtcNow - written).TotalSeconds < st.Def.Every)
         {
            st.NextDue = written.AddSeconds(st.Def.Every);
            st.LastCheck = written;
            st.Count = cal.Count;
            st.Status = "OK (saved copy)";
            st.FirstDone = true;
         }
      }
      catch (Exception) { cal = new List<CalEvent>(); }
      BuildCcyList();
   }

   void BuildCcyList()
   {
      bool was = loading;
      loading = true;
      string cur = calCcy.SelectedIndex > 0 ? (string)calCcy.SelectedItem : set.Get("cal_ccy", "");
      calCcy.Items.Clear();
      calCcy.Items.Add("All currencies");
      foreach (string c in cal.Select(e => e.Currency).Where(c => c != "").Distinct().OrderBy(c => c)) calCcy.Items.Add(c);
      SelectText(calCcy, cur, 0);
      loading = was;
   }

   bool CalShown(CalEvent e, DateTime now)
   {
      if (e.Impact == "High") { if (!calHigh.Checked) return false; }
      else if (e.Impact == "Medium") { if (!calMed.Checked) return false; }
      else if (!calLow.Checked) return false;
      if (calCcy.SelectedIndex > 0 && e.Currency != (string)calCcy.SelectedItem) return false;
      if (!calPast.Checked && CalPast(e, now)) return false;
      return true;
   }

   // an event stays "current" for 15 minutes after its time
   static bool CalPast(CalEvent e, DateTime now)
   {
      return e.Time < now.AddMinutes(-15);
   }

   void RebuildCal()
   {
      DateTime now = DateTime.UtcNow;
      List<ListViewItem> rows = new List<ListViewItem>();
      foreach (CalEvent e in cal)
      {
         if (!CalShown(e, now)) continue;
         DateTime t = e.Time.ToLocalTime();
         ListViewItem li = new ListViewItem(t.ToString("ddd d", Inv));
         li.SubItems.Add(t.ToString("HH:mm", Inv));
         li.SubItems.Add(Ago(e.Time, now));
         li.SubItems.Add(e.Currency);
         li.SubItems.Add(e.Impact);
         li.SubItems.Add(e.Title);
         li.SubItems.Add(e.Forecast);
         li.SubItems.Add(e.Previous);
         li.Tag = e;
         rows.Add(li);
      }
      calList.BeginUpdate();
      calList.Items.Clear();
      calList.Items.AddRange(rows.ToArray());
      StyleCal(now);
      calList.EndUpdate();
   }

   void StyleCal(DateTime now)
   {
      bool next = false;
      foreach (ListViewItem li in calList.Items)
      {
         CalEvent e = (CalEvent)li.Tag;
         bool past = CalPast(e, now);
         li.ForeColor = past ? SystemColors.GrayText
            : e.Impact == "High" ? Red : e.Impact == "Medium" ? Orange : e.Impact == "Low" ? Olive : SystemColors.GrayText;
         bool isNext = !next && e.Time >= now.AddMinutes(-1);
         if (isNext) next = true;
         li.Font = isNext ? fBold : calList.Font;
      }
   }

   void UpdateCalTimes(DateTime now)
   {
      foreach (ListViewItem li in calList.Items)
         if (!calPast.Checked && CalPast((CalEvent)li.Tag, now))
         {
            RebuildCal();
            return;
         }
      calList.BeginUpdate();
      foreach (ListViewItem li in calList.Items) li.SubItems[2].Text = Ago(((CalEvent)li.Tag).Time, now);
      StyleCal(now);
      calList.EndUpdate();
   }

   CalEvent NextHigh(DateTime now)
   {
      foreach (CalEvent e in cal)
         if (e.Impact == "High" && e.Time >= now.AddMinutes(-1)
            && (calCcy.SelectedIndex <= 0 || e.Currency == (string)calCcy.SelectedItem)) return e;
      return null;
   }

   void CheckWarn(DateTime now)
   {
      if (!calWarn.Checked) return;
      foreach (CalEvent e in cal)
      {
         if (e.Impact != "High") continue;
         if (calCcy.SelectedIndex > 0 && e.Currency != (string)calCcy.SelectedItem) continue;
         double m = (e.Time - now).TotalMinutes;
         if (m <= 0 || m > WarnMinutes || !warned.Add(e.Key)) continue;
         if (soundMode.SelectedIndex != 2) SystemSounds.Exclamation.Play();
         balloonItem = null;
         string text = e.Title + (e.Forecast != "" ? "   forecast " + e.Forecast : "") + (e.Previous != "" ? ", previous " + e.Previous : "");
         tray.ShowBalloonTip(10000, "In " + Math.Ceiling(m) + " min: " + e.Currency + ", high impact", Trunc(text, 250), ToolTipIcon.Warning);
      }
   }

   //+---------------------------------------------------------------+
   //| Sources tab and status line                                    |
   //+---------------------------------------------------------------+
   void RebuildSources()
   {
      srcList.BeginUpdate();
      srcList.Items.Clear();
      foreach (FeedState st in feeds)
      {
         ListViewItem li = new ListViewItem(new string[8]);
         li.Tag = st;
         FillSource(li, st);
         srcList.Items.Add(li);
      }
      srcList.EndUpdate();
   }

   void UpdateSourceRow(FeedState st)
   {
      foreach (ListViewItem li in srcList.Items)
         if (li.Tag == st)
         {
            FillSource(li, st);
            return;
         }
   }

   void FillSource(ListViewItem li, FeedState st)
   {
      string[] v =
      {
         st.Def.Name,
         Config.KindLabel(st.Def.Kind),
         EveryText(st.Def.Every),
         st.Fails > 0 ? st.Status + " (try " + st.Fails + ", next " + st.NextDue.ToLocalTime().ToString("HH:mm", Inv) + ")" : st.Status,
         st.LastCheck == DateTime.MinValue ? "" : st.Count.ToString(Inv),
         st.Newest == DateTime.MinValue ? "" : TimeText(st.Newest),
         st.LastCheck == DateTime.MinValue ? "" : st.LastCheck.ToLocalTime().ToString("HH:mm:ss", Inv),
         st.Def.Url
      };
      for (int i = 0; i < v.Length; i++)
         if (li.SubItems[i].Text != v[i]) li.SubItems[i].Text = v[i];
      li.ForeColor = st.Fails > 0 ? Red : SystemColors.WindowText;
   }

   static string EveryText(int s)
   {
      if (s % 3600 == 0) return s / 3600 + " h";
      if (s % 60 == 0) return s / 60 + " min";
      return s + " s";
   }

   void UpdateStatus()
   {
      DateTime now = DateTime.UtcNow, last = DateTime.MinValue;
      int ok = 0, bad = 0;
      foreach (FeedState st in feeds)
      {
         if (st.Fails > 0) bad++;
         else if (st.LastCheck != DateTime.MinValue) ok++;
         if (st.LastCheck > last) last = st.LastCheck;
      }
      string s = (last == DateTime.MinValue ? "Starting" : "Checked " + last.ToLocalTime().ToString("HH:mm:ss", Inv))
         + Dot + ok + " of " + feeds.Count + " feeds OK";
      if (bad > 0) s += Dot + bad + " failing (Sources tab)";
      if (problems.Count > 0) s += Dot + "feeds.txt / tags.txt problem (Sources tab)";
      s += Dot + items.Count.ToString("N0", Inv) + " headlines";
      if (stLeft.Text != s) stLeft.Text = s;
      stLeft.ForeColor = bad > 0 || problems.Count > 0 ? Red : SystemColors.ControlText;
      CalEvent nx = NextHigh(now);
      FeedState cs = feeds.FirstOrDefault(f => f.Def.Kind == "Calendar");
      string r = cal.Count == 0 && cs != null && cs.Fails > 0
            ? "Calendar: " + cs.Status + ", next try " + cs.NextDue.ToLocalTime().ToString("HH:mm", Inv)
         : cal.Count == 0 ? "Calendar not read yet"
         : nx == null ? "No more high-impact events this week"
         : "Next high impact: " + nx.Currency + " " + nx.Title + ", " + nx.Time.ToLocalTime().ToString("ddd HH:mm", Inv) + " (" + Ago(nx.Time, now) + ")";
      if (stRight.Text != r) stRight.Text = r;
   }

   //+---------------------------------------------------------------+
   //| Saved headlines (items.tsv)                                    |
   //+---------------------------------------------------------------+
   void LoadItems()
   {
      if (!File.Exists(Config.ItemsFile)) return;
      DateTime oldest = DateTime.UtcNow.AddDays(-KeepDays);
      try
      {
         foreach (string line in File.ReadAllLines(Config.ItemsFile, Encoding.UTF8))
         {
            if (line.StartsWith("#")) continue;
            string[] p = line.Split('\t');
            if (p.Length < 9) continue;
            long t, seen;
            if (!long.TryParse(p[0], out t) || !long.TryParse(p[1], out seen)) continue;
            NewsItem it = new NewsItem();
            it.Time = new DateTime(t, DateTimeKind.Utc);
            if (it.Time < oldest) continue;
            it.Seen = new DateTime(seen, DateTimeKind.Utc);
            it.Feed = Unesc(p[2]);
            it.Kind = Unesc(p[3]);
            it.Source = Unesc(p[4]);
            it.Link = Unesc(p[5]);
            it.Title = Unesc(p[6]);
            it.Summary = Unesc(p[7]);
            it.Also.AddRange(Config.SplitList(Unesc(p[8])));
            it.Key = FeedReader.Key(it.Title);
            if (it.Key.Length < 6 || byKey.ContainsKey(it.Key)) continue;
            Refresh(it);
            byKey[it.Key] = it;
            items.Add(it);
         }
      }
      catch (IOException) { }
      items.Sort(delegate(NewsItem a, NewsItem b) { return b.Time.CompareTo(a.Time); });
   }

   void SaveItems()
   {
      DateTime oldest = DateTime.UtcNow.AddDays(-KeepDays);
      bool trimmed = false;
      while (items.Count > 0 && (items.Count > MaxItems || items[items.Count - 1].Time < oldest))
      {
         byKey.Remove(items[items.Count - 1].Key);
         items.RemoveAt(items.Count - 1);
         trimmed = true;
      }
      if (trimmed && !closing) RebuildList();
      StringBuilder sb = new StringBuilder();
      sb.Append("# NewsDesk " + Program.Version + " headlines: time, seen (UTC ticks), feed, kind, source, link, title, summary, also\n");
      foreach (NewsItem it in items)
      {
         string sum = it.Summary.Length > 1500 ? it.Summary.Substring(0, 1500) + " ..." : it.Summary;
         sb.Append(it.Time.Ticks).Append('\t').Append(it.Seen.Ticks).Append('\t')
           .Append(Esc(it.Feed)).Append('\t').Append(Esc(it.Kind)).Append('\t').Append(Esc(it.Source)).Append('\t')
           .Append(Esc(it.Link)).Append('\t').Append(Esc(it.Title)).Append('\t').Append(Esc(sum)).Append('\t')
           .Append(Esc(string.Join(",", it.Also))).Append('\n');
      }
      string tmp = Config.ItemsFile + ".tmp";
      try
      {
         File.WriteAllText(tmp, sb.ToString(), new UTF8Encoding(false));
         if (File.Exists(Config.ItemsFile)) File.Delete(Config.ItemsFile);
         File.Move(tmp, Config.ItemsFile);
      }
      catch (IOException) { }
      catch (UnauthorizedAccessException) { }
   }

   static string Esc(string s)
   {
      return (s ?? "").Replace("\\", "\\\\").Replace("\t", "\\t").Replace("\r", "").Replace("\n", "\\n");
   }

   static string Unesc(string s)
   {
      if (s.IndexOf('\\') < 0) return s;
      StringBuilder sb = new StringBuilder(s.Length);
      for (int i = 0; i < s.Length; i++)
      {
         char c = s[i];
         if (c == '\\' && i + 1 < s.Length)
         {
            char n = s[++i];
            sb.Append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
         }
         else sb.Append(c);
      }
      return sb.ToString();
   }

   //+---------------------------------------------------------------+
   //| Window                                                         |
   //+---------------------------------------------------------------+
   void OnKey(object sender, KeyEventArgs e)
   {
      if (e.Control && e.KeyCode == Keys.F)
      {
         tabs.SelectedTab = tabNews;
         search.Focus();
         search.SelectAll();
         e.Handled = true;
         e.SuppressKeyPress = true;
      }
      else if (e.KeyCode == Keys.F5)
      {
         CheckAllNow();
         e.Handled = true;
      }
   }

   void ShowWindow()
   {
      if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
      Show();
      Activate();
   }

   void OnClosing()
   {
      closing = true;
      tick.Stop();
      SaveItems();
      if (shots == null) SaveSettings();
      tray.Visible = false;
      tray.Dispose();
   }

   void Notepad(string path)
   {
      Shell("notepad.exe", "\"" + path + "\"");
   }

   void Shell(string file, string args)
   {
      try
      {
         ProcessStartInfo p = new ProcessStartInfo(file);
         if (args != null) p.Arguments = args;
         p.UseShellExecute = true;
         Process.Start(p);
      }
      catch (Exception ex)
      {
         MessageBox.Show(this, ex.Message, "NewsDesk", MessageBoxButtons.OK, MessageBoxIcon.Warning);
      }
   }
}
