#define NOMINMAX
#include <windows.h>
#include <objidl.h>
#include <dwmapi.h>
#include <shlwapi.h>
#include <algorithm>
namespace Gdiplus { using std::min; using std::max; }
#include <gdiplus.h>
#include "loader.h"
using namespace Gdiplus;

static Bitmap *icon;
static float scale;
static BOOL moves = TRUE;
static ULONGLONG begun;

static Color colour(int rgb, double alpha = 1) {
    return Color(BYTE(alpha * 255), BYTE(rgb >> 16), BYTE(rgb >> 8), BYTE(rgb));
}

static void paint(HDC screen, int side) {
    Bitmap picture(side, side, PixelFormat32bppPARGB);
    Graphics pen(&picture);
    pen.Clear(colour(LOADER_PAGE));
    pen.ScaleTransform(scale, scale);
    pen.SetSmoothingMode(SmoothingModeAntiAlias);
    pen.SetInterpolationMode(InterpolationModeHighQualityBicubic);
    pen.SetTextRenderingHint(TextRenderingHintAntiAliasGridFit);
    if (icon) pen.DrawImage(icon, RectF((LOADER_SIDE - LOADER_ICON) / 2.f, LOADER_ICON_TOP, LOADER_ICON, LOADER_ICON));
    Font font(L"Segoe UI", 15, FontStyleRegular, UnitPixel);
    StringFormat centred;
    centred.SetAlignment(StringAlignmentCenter);
    SolidBrush text(colour(LOADER_TEXT));
    pen.DrawString(L"" LOADER_WORDS, -1, &font, RectF(0, LOADER_WORDS_TOP, LOADER_SIDE, 30), &centred, &text);
    double seconds = (GetTickCount64() - begun) / 1000.0;
    for (int dot = 0; dot < LOADER_DOTS; dot++) {
        SolidBrush water(colour(LOADER_WATER, loader_dot(dot, seconds, !moves)));
        pen.FillRectangle(&water, loader_dot_left(dot), LOADER_DOTS_TOP, LOADER_DOT, LOADER_DOT);
    }
    Graphics(screen).DrawImage(&picture, 0, 0, side, side);
}

static LRESULT CALLBACK heard(HWND window, UINT message, WPARAM one, LPARAM two) {
    switch (message) {
        case WM_TIMER: InvalidateRect(window, nullptr, FALSE); return 0;
        case WM_ERASEBKGND: return 1;
        case WM_PAINT: {
            PAINTSTRUCT part;
            RECT size;
            GetClientRect(window, &size);
            paint(BeginPaint(window, &part), size.right);
            EndPaint(window, &part);
            return 0;
        }
        case WM_DESTROY: PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(window, message, one, two);
}

extern "C" void loader(const unsigned char *png, int length) {
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    GdiplusStartupInput input;
    ULONG_PTR token;
    if (GdiplusStartup(&token, &input, nullptr) != Ok) return;
    if (IStream *stream = SHCreateMemStream(png, length)) icon = Bitmap::FromStream(stream);
    SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, &moves, 0);
    begun = GetTickCount64();
    WNDCLASSW kind{};
    kind.lpfnWndProc = heard;
    kind.hInstance = GetModuleHandleW(nullptr);
    kind.hCursor = LoadCursorW(nullptr, MAKEINTRESOURCEW(32512)); /* IDC_ARROW, which is no wide string here. */
    kind.lpszClassName = L"zerohead-loader";
    RegisterClassW(&kind);
    /* On the screen that the person works at. */
    POINT mouse{};
    GetCursorPos(&mouse);
    MONITORINFO monitor{sizeof monitor};
    GetMonitorInfoW(MonitorFromPoint(mouse, MONITOR_DEFAULTTOPRIMARY), &monitor);
    RECT area = monitor.rcWork;
    HWND window = CreateWindowExW(WS_EX_TOOLWINDOW, kind.lpszClassName, L"" LOADER_WORDS, WS_POPUP,
        area.left, area.top, 1, 1, nullptr, nullptr, kind.hInstance, nullptr);
    if (!window) return;
    scale = GetDpiForWindow(window) / 96.f;
    int side = int(LOADER_SIDE * scale);
    DWORD round = 2; /* DWMWCP_ROUND. Windows 10 does not know it and draws corners. */
    DwmSetWindowAttribute(window, 33, &round, sizeof round);
    SetWindowPos(window, HWND_TOP, (area.left + area.right - side) / 2, (area.top + area.bottom - side) / 2, side, side, SWP_SHOWWINDOW);
    SetForegroundWindow(window);
    if (moves) SetTimer(window, 1, 33, nullptr);
    MSG message;
    while (GetMessageW(&message, nullptr, 0, 0) > 0) DispatchMessageW(&message);
}
