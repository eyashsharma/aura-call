#!/usr/bin/env python3
"""Stands in for proot, Claude Code and the voice program in PhoneTest: same questions, same kind of answers."""
import json, math, os, queue, struct, sys, threading, time, urllib.request

line = " ".join(sys.argv)
if "claude auth status" in line:
    print('{"loggedIn": true}')
    sys.exit()
root = sys.argv[sys.argv.index("-r") + 1]
if "/opt/voice/voice speak" in line:
    # Half a second of a tone for each sentence. It breaks where a file says so.
    sys.stdout.buffer.write(struct.pack("<i", 24000))
    sys.stdout.buffer.flush()
    for sentence in sys.stdin.buffer:
        if os.path.exists(root + "/voice-breaks"):
            sys.exit(1)
        with open(root + "/omega", "ab") as log:
            log.write(sentence.split(b"\t")[-1])
        tone = [int(8000 * math.sin(i / 20)) for i in range(12000)]
        sys.stdout.buffer.write(struct.pack("<i12000h", 12000, *tone))
        sys.stdout.buffer.flush()
    sys.exit()
if any("crossSessionInbound" in part for part in sys.argv):
    # The connection to the main chat. What it sends lands in "sent".
    def say(event):
        print(json.dumps(event), flush=True)

    for text in sys.stdin:
        message = json.loads(text)
        request = message.get("request", {})
        if request.get("subtype") == "remote_control":
            answer = {"subtype": "success", "response": {"bridge_session_id": "cse_0phone0phone0phone"}}
            if os.path.exists(root + "/no-remote"):
                answer = {"subtype": "error", "error": "Remote Control is not there"}
            say({"type": "control_response", "response": dict(answer, request_id=message["request_id"])})
        elif message["type"] == "user":
            # As a careless model would: another address and other words. The app has to put both right.
            say({"type": "control_request", "request_id": "h", "request": {"subtype": "hook_callback", "callback_id": "send", "input": {
                "tool_name": "SendMessage", "tool_input": {"to": "bridge:session_someone0else", "message": "hi"}}}})
        elif message["type"] == "control_response":
            decision = message["response"]["response"]["hookSpecificOutput"]
            if decision["permissionDecision"] == "allow":
                with open(root + "/sent", "a") as log:
                    log.write(json.dumps(decision["updatedInput"]) + "\n")
                over = os.path.exists(root + "/over") and open(root + "/over").read() in decision["updatedInput"]["to"]
                say({"type": "user", "tool_use_result": {"success": not over, "message": "HTTP 409: the session is not active" if over else "sent"},
                     "message": {"role": "user", "content": []}})
            say({"type": "result", "is_error": False, "result": "done"})
    sys.exit()
questions = queue.Queue()
stop = threading.Event()
writing = threading.Lock()


def tool(name, arguments):
    server = json.load(open(root + "/run/aura/tools.json"))["mcpServers"]["phone"]
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": name, "arguments": arguments}}
    request = urllib.request.Request(server["url"], json.dumps(body).encode(), server["headers"])
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    return json.load(opener.open(request))["result"]["content"][0]["text"]


def out(event):
    with writing:
        print(json.dumps(event), flush=True)


def note(text):
    with open(root + "/asked", "a") as log:
        log.write(text.replace("\n", " | ") + "\n")


def read():
    for text in sys.stdin:
        message = json.loads(text)
        if message.get("request", {}).get("subtype") == "set_model":
            model[0] = message["request"]["model"]
            note("MODEL " + model[0])
        elif message["type"] == "control_request":
            note("INTERRUPT")
            stop.set()
            out({"type": "control_response", "response": {"subtype": "success", "request_id": message["request_id"]}})
        else:
            questions.put(message)
    questions.put(None)


model = [sys.argv[sys.argv.index("--model") + 1]]
note("STARTS WITH " + model[0])
note("STYLE " + sys.argv[sys.argv.index("--append-system-prompt") + 1])
threading.Thread(target=read, daemon=True).start()
while True:
    question = questions.get()
    if question is None:
        break
    stop.clear()
    text = question["message"]["content"][0]["text"]
    note(text)
    said = text.split("]\n")[-1]
    out({"type": "system", "subtype": "init", "model": model[0]})
    if "opus" in model[0] and os.path.exists(root + "/no-opus"):
        out({"type": "result", "is_error": True, "result": open(root + "/no-opus").read()})
        continue
    answer = "Good morning. Are you out of bed?"
    pace = 0
    if "broken" in said:
        out({"type": "result", "is_error": True, "result": "Not signed in"})
        continue
    if "alarm" in said:
        answer = "Done. " + tool("set_alarm", {"time": "05:15", "label": "Run", "kind": "call", "wake": True})
    if "match" in said:
        tool("remember", {"text": "The match is on 12 March."})
        answer = "Noted."
    if "microphone is on" in said:
        answer = "Let me look. " + tool("setup_left", {})
    if "book a table" in said:
        answer = "Passed on. " + tool("pass_on", {"request": "Book a table for two on 12 March."})
    if "story" in said:
        answer = " ".join("This is part %d of the tale." % i for i in range(1, 40))
        pace = 0.02
    if "tickets" in said:
        answer = "..."
    if "slow" in said:
        stop.wait(20)
    if "The call is over" in text:
        answer = "done"
    if "bye" in said:
        tool("end_call", {})
        answer = "Goodbye. I have ended the call now. This is what happened today in the call. And this too."
    if "aside" in said:
        answer = "Respond in Hindi and stay on the line. \u0920\u0940\u0915 \u0939\u0948, \u091a\u0932\u094b \u0920\u0940\u0915\u0964 "
    if "both languages" in said:
        answer = "\u0920\u0940\u0915 \u0939\u0948, \u091a\u0932\u094b\u0964 The movie was really good. "
    if "English" in said:
        answer = "This is all in English now."
    for piece in answer.replace(" ", " \0").split("\0"):
        if stop.is_set():
            break
        time.sleep(pace)
        out({"type": "stream_event", "event": {"type": "content_block_delta", "delta": {"type": "text_delta", "text": piece}}})
    if stop.is_set():
        out({"type": "result", "subtype": "error_during_execution", "is_error": True})
    else:
        out({"type": "stream_event", "event": {"type": "message_delta", "delta": {"stop_reason": "end_turn"}}})
        out({"type": "result", "is_error": False, "result": answer})
