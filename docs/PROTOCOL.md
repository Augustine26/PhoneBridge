# PhoneBridge protocol

WebSocket, phone is the server on port **8765**, PC is the client. JSON text messages: `{"type": ...}`.
Binary messages from the phone are JPEG screen frames.

First message from PC must be `{"type":"hello","code":"123456"}`. Wrong code closes the socket.

| PC → phone | Phone → PC |
|---|---|
| `hello {code}` | `hello_ok {device, android, screenAvailable, controlEnabled}` |
| `getSms {limit}` | `sms {items:[{address, body, date, box}]}` (box 1 = received, 2 = sent) |
| `sendSms {to, body}` | `sendSms_result {ok}` |
| `call {number}`, `endCall` | |
| `wake` | |
| `listFiles` | `files {items:[{name,size}]}` |
| `getFile {name}` | `fileData {name, seq, last, data(base64)}` ... |
| `putFile {name, seq, last, data}` | `putFile_done {name}` |
| `screenStart`, `screenStop` | `screen_state {available, active}`, then binary JPEG frames |
| `tap {x,y}` (0..1), `swipe {x1,y1,x2,y2,ms}`, `key {name: back/home/recents}` | |
| `ping` | `pong` |
| | `notification {app,title,text,time}` (pushed) |
| | `error {for, message}` |

Phone files live in the app folder `Android/data/com.phonebridge/files/PhoneBridge/`.
