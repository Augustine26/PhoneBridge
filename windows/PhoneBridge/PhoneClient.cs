using System.IO;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;

namespace PhoneBridge;

/// <summary>WebSocket client that talks to the Android app. See docs/PROTOCOL.md.</summary>
public class PhoneClient
{
    private ClientWebSocket? _ws;
    private CancellationTokenSource? _cts;

    public event Action<JsonElement>? OnJson;
    public event Action<byte[]>? OnFrame;
    public event Action<string>? OnDisconnected;

    public bool IsConnected => _ws?.State == WebSocketState.Open;

    public async Task ConnectAsync(string ip, string code)
    {
        await DisconnectAsync();
        _ws = new ClientWebSocket();
        _cts = new CancellationTokenSource();
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(8));
        await _ws.ConnectAsync(new Uri($"ws://{ip}:8765"), timeout.Token);
        await SendAsync(new { type = "hello", code });
        _ = Task.Run(ReceiveLoop);
    }

    public async Task DisconnectAsync()
    {
        try { _cts?.Cancel(); } catch { }
        try
        {
            if (_ws is { State: WebSocketState.Open })
                await _ws.CloseAsync(WebSocketCloseStatus.NormalClosure, "bye", CancellationToken.None);
        }
        catch { }
        _ws?.Dispose(); _ws = null;
    }

    private readonly SemaphoreSlim _sendLock = new(1, 1);

    public async Task SendAsync(object message)
    {
        if (_ws is not { State: WebSocketState.Open }) throw new InvalidOperationException("Not connected");
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(message));
        await _sendLock.WaitAsync();
        try { await _ws.SendAsync(bytes, WebSocketMessageType.Text, true, CancellationToken.None); }
        finally { _sendLock.Release(); }
    }

    private async Task ReceiveLoop()
    {
        var ws = _ws!;
        var buf = new byte[64 * 1024];
        try
        {
            while (ws.State == WebSocketState.Open)
            {
                using var ms = new MemoryStream();
                WebSocketReceiveResult r;
                do
                {
                    r = await ws.ReceiveAsync(buf, _cts!.Token);
                    if (r.MessageType == WebSocketMessageType.Close)
                    {
                        OnDisconnected?.Invoke("Phone closed the connection (wrong code?)");
                        return;
                    }
                    ms.Write(buf, 0, r.Count);
                } while (!r.EndOfMessage);

                if (r.MessageType == WebSocketMessageType.Binary) OnFrame?.Invoke(ms.ToArray());
                else
                {
                    using var doc = JsonDocument.Parse(ms.ToArray());
                    OnJson?.Invoke(doc.RootElement.Clone());
                }
            }
        }
        catch (Exception ex) { OnDisconnected?.Invoke(ex.Message); }
    }
}
