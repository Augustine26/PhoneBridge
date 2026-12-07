using System.Collections.ObjectModel;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media.Imaging;
using Microsoft.Win32;

namespace PhoneBridge;

public partial class MainWindow : Window
{
    private readonly PhoneClient _phone = new();
    private readonly ObservableCollection<string> _sms = new();
    private readonly ObservableCollection<string> _notifs = new();
    private readonly ObservableCollection<string> _files = new();
    private readonly Dictionary<string, FileStream> _downloads = new();
    private readonly string _saveDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "PhoneBridge");
    private readonly List<string> _smsAddresses = new();
    private Point _downPos;

    public MainWindow()
    {
        InitializeComponent();
        SmsList.ItemsSource = _sms; NotifList.ItemsSource = _notifs; FileList.ItemsSource = _files;
        IpBox.Text = Properties_Load("ip"); CodeBox.Text = Properties_Load("code");
        _phone.OnJson += j => Dispatcher.Invoke(() => HandleJson(j));
        _phone.OnFrame += bytes => Dispatcher.Invoke(() => ShowFrame(bytes));
        _phone.OnDisconnected += why => Dispatcher.Invoke(() => StatusText.Text = "Disconnected: " + why);
        Directory.CreateDirectory(_saveDir);
    }

    // ---- tiny settings store (last IP and code) ----
    private static string SettingsFile => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PhoneBridge.json");
    private static string Properties_Load(string key)
    {
        try { return JsonSerializer.Deserialize<Dictionary<string, string>>(File.ReadAllText(SettingsFile))![key]; }
        catch { return ""; }
    }
    private void Properties_Save() =>
        File.WriteAllText(SettingsFile, JsonSerializer.Serialize(new Dictionary<string, string>
            { ["ip"] = IpBox.Text.Trim(), ["code"] = CodeBox.Text.Trim() }));

    private async Task Safe(Func<Task> act)
    {
        try { await act(); }
        catch (Exception ex) { StatusText.Text = "Error: " + ex.Message; }
    }

    // ---- connection ----
    private async void Connect_Click(object s, RoutedEventArgs e) => await Safe(async () =>
    {
        StatusText.Text = "Connecting...";
        await _phone.ConnectAsync(IpBox.Text.Trim(), CodeBox.Text.Trim());
        Properties_Save();
    });

    private async void Wake_Click(object s, RoutedEventArgs e) => await Safe(() => _phone.SendAsync(new { type = "wake" }));

    // ---- incoming ----
    private void HandleJson(JsonElement j)
    {
        var type = j.GetProperty("type").GetString();
        switch (type)
        {
            case "hello_ok":
                StatusText.Text = $"Connected to {j.GetProperty("device").GetString()} " +
                    $"(screen share {(j.GetProperty("screenAvailable").GetBoolean() ? "ready" : "not allowed yet")}, " +
                    $"control {(j.GetProperty("controlEnabled").GetBoolean() ? "on" : "off")})";
                break;
            case "sms":
                _sms.Clear(); _smsAddresses.Clear();
                foreach (var m in j.GetProperty("items").EnumerateArray())
                {
                    var when = DateTimeOffset.FromUnixTimeMilliseconds(m.GetProperty("date").GetInt64()).LocalDateTime;
                    var dir = m.GetProperty("box").GetInt32() == 2 ? "You → " : "";
                    var addr = m.GetProperty("address").GetString() ?? "";
                    _smsAddresses.Add(addr);
                    _sms.Add($"{dir}{addr}   {when:g}\n{m.GetProperty("body").GetString()}");
                }
                break;
            case "sendSms_result": StatusText.Text = "SMS sent"; SmsBody.Clear(); break;
            case "notification":
                _notifs.Insert(0, $"{j.GetProperty("app").GetString()}: {j.GetProperty("title").GetString()}\n" +
                                  $"{j.GetProperty("text").GetString()}");
                break;
            case "files":
                _files.Clear();
                foreach (var f in j.GetProperty("items").EnumerateArray())
                    _files.Add($"{f.GetProperty("name").GetString()}");
                break;
            case "fileData": SaveChunk(j); break;
            case "putFile_done": StatusText.Text = "Sent: " + j.GetProperty("name").GetString(); break;
            case "screen_state":
                if (!j.GetProperty("available").GetBoolean())
                    StatusText.Text = "On the phone, open PhoneBridge and tap 'Allow screen sharing' first.";
                break;
            case "error":
                StatusText.Text = $"Phone error ({j.GetProperty("for").GetString()}): {j.GetProperty("message").GetString()}";
                break;
        }
    }

    // ---- SMS ----
    private async void RefreshSms_Click(object s, RoutedEventArgs e) =>
        await Safe(() => _phone.SendAsync(new { type = "getSms", limit = 150 }));

    private void SmsList_Selected(object s, SelectionChangedEventArgs e)
    {
        if (SmsList.SelectedIndex >= 0 && SmsList.SelectedIndex < _smsAddresses.Count)
            SmsTo.Text = _smsAddresses[SmsList.SelectedIndex];
    }

    private async void SendSms_Click(object s, RoutedEventArgs e) => await Safe(() =>
        _phone.SendAsync(new { type = "sendSms", to = SmsTo.Text.Trim(), body = SmsBody.Text }));

    // ---- calls ----
    private async void Call_Click(object s, RoutedEventArgs e) => await Safe(() =>
        _phone.SendAsync(new { type = "call", number = CallNumber.Text.Trim() }));
    private async void EndCall_Click(object s, RoutedEventArgs e) => await Safe(() =>
        _phone.SendAsync(new { type = "endCall" }));

    // ---- files ----
    private async void ListFiles_Click(object s, RoutedEventArgs e) =>
        await Safe(() => _phone.SendAsync(new { type = "listFiles" }));

    private async void GetFile_Click(object s, RoutedEventArgs e)
    {
        if (FileList.SelectedItem is string name)
        {
            StatusText.Text = "Downloading " + name + "...";
            await Safe(() => _phone.SendAsync(new { type = "getFile", name }));
        }
    }

    private async void SendFile_Click(object s, RoutedEventArgs e)
    {
        var dlg = new OpenFileDialog();
        if (dlg.ShowDialog() != true) return;
        await Safe(async () =>
        {
            var name = Path.GetFileName(dlg.FileName);
            await using var fs = File.OpenRead(dlg.FileName);
            var buf = new byte[192 * 1024];
            int seq = 0;
            while (true)
            {
                int n = await fs.ReadAsync(buf);
                bool last = n < buf.Length;
                await _phone.SendAsync(new { type = "putFile", name, seq = seq++, last,
                    data = Convert.ToBase64String(buf, 0, n) });
                StatusText.Text = $"Sending {name}... {fs.Position * 100 / Math.Max(1, fs.Length)}%";
                if (last) break;
            }
        });
    }

    private void SaveChunk(JsonElement j)
    {
        var name = Path.GetFileName(j.GetProperty("name").GetString()!);
        var bytes = Convert.FromBase64String(j.GetProperty("data").GetString()!);
        if (j.GetProperty("seq").GetInt32() == 0)
            _downloads[name] = new FileStream(Path.Combine(_saveDir, name), FileMode.Create);
        if (_downloads.TryGetValue(name, out var fs))
        {
            fs.Write(bytes);
            if (j.GetProperty("last").GetBoolean())
            {
                fs.Dispose(); _downloads.Remove(name);
                StatusText.Text = $"Saved to {Path.Combine(_saveDir, name)}";
            }
        }
    }

    // ---- screen ----
    private async void ScreenStart_Click(object s, RoutedEventArgs e) =>
        await Safe(() => _phone.SendAsync(new { type = "screenStart" }));
    private async void ScreenStop_Click(object s, RoutedEventArgs e) =>
        await Safe(() => _phone.SendAsync(new { type = "screenStop" }));
    private async void Key_Click(object s, RoutedEventArgs e) =>
        await Safe(() => _phone.SendAsync(new { type = "key", name = (string)((Button)s).Tag }));

    private void ShowFrame(byte[] jpeg)
    {
        var bmp = new BitmapImage();
        bmp.BeginInit();
        bmp.CacheOption = BitmapCacheOption.OnLoad;
        bmp.StreamSource = new MemoryStream(jpeg);
        bmp.EndInit(); bmp.Freeze();
        ScreenImage.Source = bmp;
    }

    /// <summary>Convert a mouse position over the letter-boxed image to 0..1 phone-screen coordinates.</summary>
    private (double x, double y)? ToPhone(Point p)
    {
        if (ScreenImage.Source is not BitmapSource src) return null;
        double aw = ScreenImage.ActualWidth, ah = ScreenImage.ActualHeight;
        double scale = Math.Min(aw / src.PixelWidth, ah / src.PixelHeight);
        double w = src.PixelWidth * scale, h = src.PixelHeight * scale;
        double x = (p.X - (aw - w) / 2) / w, y = (p.Y - (ah - h) / 2) / h;
        return (x is >= 0 and <= 1 && y is >= 0 and <= 1) ? (x, y) : null;
    }

    private void Screen_Down(object s, MouseButtonEventArgs e) => _downPos = e.GetPosition(ScreenImage);

    private async void Screen_Up(object s, MouseButtonEventArgs e)
    {
        var a = ToPhone(_downPos); var b = ToPhone(e.GetPosition(ScreenImage));
        if (a is null || b is null) return;
        bool moved = Math.Abs(a.Value.x - b.Value.x) + Math.Abs(a.Value.y - b.Value.y) > 0.02;
        await Safe(() => moved
            ? _phone.SendAsync(new { type = "swipe", x1 = a.Value.x, y1 = a.Value.y, x2 = b.Value.x, y2 = b.Value.y, ms = 250 })
            : _phone.SendAsync(new { type = "tap", x = a.Value.x, y = a.Value.y }));
    }

    protected override async void OnClosed(EventArgs e) { await _phone.DisconnectAsync(); base.OnClosed(e); }
}
