"""osu! 터치 타블릿 서버.

휴대폰/태블릿 브라우저에서 보낸 터치 좌표를 PC 마우스 절대 좌표로,
K1/K2 버튼을 키보드 입력(기본 Z/X)으로 바꿔 줍니다.

실행:  python server.py            (기본 포트 8765)
       python server.py --port 9000 --screen 1920x1080
"""

import argparse
import asyncio
import json
import socket
import sys
from pathlib import Path

from aiohttp import WSMsgType, web
from pynput.keyboard import Controller as KeyController
from pynput.keyboard import Key
from pynput.mouse import Button
from pynput.mouse import Controller as MouseController

WEB_DIR = Path(__file__).resolve().parent.parent / "web"


def enable_dpi_awareness() -> None:
    """Windows 배율(125%, 150%...)에서도 실제 픽셀 좌표를 쓰도록 설정."""
    if sys.platform != "win32":
        return
    import ctypes

    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass


def detect_screen() -> tuple[int, int]:
    if sys.platform == "win32":
        import ctypes

        u = ctypes.windll.user32
        return u.GetSystemMetrics(0), u.GetSystemMetrics(1)
    try:
        import tkinter

        root = tkinter.Tk()
        root.withdraw()
        size = root.winfo_screenwidth(), root.winfo_screenheight()
        root.destroy()
        return size
    except Exception:
        return 1920, 1080


def lan_ip() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


SPECIAL_KEYS = {
    "space": Key.space,
    "shift": Key.shift,
    "ctrl": Key.ctrl,
    "alt": Key.alt,
    "enter": Key.enter,
    "esc": Key.esc,
    "tab": Key.tab,
}
MOUSE_BUTTONS = {"mouse1": Button.left, "mouse2": Button.right}


class Injector:
    def __init__(self, screen_w: int, screen_h: int):
        self.w, self.h = screen_w, screen_h
        self.mouse = MouseController()
        self.kb = KeyController()
        self.held: set[str] = set()

    def move(self, nx: float, ny: float) -> None:
        nx = min(max(nx, 0.0), 1.0)
        ny = min(max(ny, 0.0), 1.0)
        self.mouse.position = (round(nx * (self.w - 1)), round(ny * (self.h - 1)))

    def _resolve(self, name: str):
        name = name.lower()
        if name in MOUSE_BUTTONS:
            return "mouse", MOUSE_BUTTONS[name]
        if name in SPECIAL_KEYS:
            return "key", SPECIAL_KEYS[name]
        if len(name) == 1:
            return "key", name
        return None, None

    def key(self, name: str, down: bool) -> None:
        kind, target = self._resolve(name)
        if kind is None:
            return
        if down:
            if name in self.held:
                return
            self.held.add(name)
            (self.mouse.press if kind == "mouse" else self.kb.press)(target)
        else:
            if name not in self.held:
                return
            self.held.discard(name)
            (self.mouse.release if kind == "mouse" else self.kb.release)(target)

    def release_all(self) -> None:
        for name in list(self.held):
            self.key(name, False)


def make_app(inj: Injector) -> web.Application:
    async def ws_handler(request: web.Request) -> web.WebSocketResponse:
        ws = web.WebSocketResponse(heartbeat=5, max_msg_size=4096)
        await ws.prepare(request)
        sock = request.transport.get_extra_info("socket") if request.transport else None
        if sock is not None:
            try:
                sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            except OSError:
                pass
        peer = request.remote
        print(f"[+] 연결됨: {peer}")
        await ws.send_str(json.dumps({"t": "hello", "w": inj.w, "h": inj.h}))
        try:
            async for msg in ws:
                if msg.type != WSMsgType.TEXT:
                    continue
                # 짧은 텍스트 프로토콜: "m x y" / "d key" / "u key" / "p id"
                parts = msg.data.split(" ")
                op = parts[0]
                try:
                    if op == "m" and len(parts) == 3:
                        inj.move(float(parts[1]), float(parts[2]))
                    elif op == "d" and len(parts) == 2:
                        inj.key(parts[1], True)
                    elif op == "u" and len(parts) == 2:
                        inj.key(parts[1], False)
                    elif op == "p" and len(parts) == 2:
                        await ws.send_str(f"p {parts[1]}")
                    elif op == "r":
                        inj.release_all()
                except ValueError:
                    continue
        finally:
            inj.release_all()
            print(f"[-] 연결 끊김: {peer}")
        return ws

    async def index(_: web.Request) -> web.FileResponse:
        return web.FileResponse(WEB_DIR / "index.html")

    app = web.Application()
    app.router.add_get("/", index)
    app.router.add_get("/ws", ws_handler)
    app.router.add_static("/", WEB_DIR)
    return app


def main() -> None:
    ap = argparse.ArgumentParser(description="osu! 터치 타블릿 서버")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--screen", help="화면 해상도 직접 지정, 예: 1920x1080")
    args = ap.parse_args()

    enable_dpi_awareness()
    if args.screen:
        w, h = (int(v) for v in args.screen.lower().split("x"))
    else:
        w, h = detect_screen()

    inj = Injector(w, h)
    print("=" * 52)
    print("  osu! 터치 타블릿 서버")
    print(f"  화면: {w} x {h}")
    print(f"  휴대폰/태블릿 브라우저에서 접속:  http://{lan_ip()}:{args.port}")
    print("  (PC와 같은 Wi-Fi에 연결되어 있어야 합니다)")
    print("=" * 52)
    web.run_app(make_app(inj), host=args.host, port=args.port, print=None)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
