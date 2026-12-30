#define NOMINMAX
#include <windows.h>
#include <wrl.h>
#include <shlwapi.h>
#include <WebView2.h>
#include <WebView2EnvironmentOptions.h>
#include <string>
#include <vector>
using namespace Microsoft::WRL;

// Assign the worker before passing it any input. All WebView2 children inherit the job.
extern "C" HANDLE watch(HANDLE child) {
    HANDLE job = CreateJobObjectW(nullptr,nullptr);
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION limits{};
    limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_JOB_MEMORY;
    limits.JobMemoryLimit = 512 * 1024 * 1024;
    if (job && SetInformationJobObject(job,JobObjectExtendedLimitInformation,&limits,sizeof limits) && AssignProcessToJobObject(job,child)) return job;
    if (job) CloseHandle(job);
    return nullptr;
}
extern "C" void finish(HANDLE job) {
    TerminateJobObject(job,1);
    JOBOBJECT_BASIC_PROCESS_ID_LIST *list;
    std::vector<unsigned char> buffer(sizeof(*list)+128*sizeof(ULONG_PTR));
    list = reinterpret_cast<JOBOBJECT_BASIC_PROCESS_ID_LIST *>(buffer.data());
    if (QueryInformationJobObject(job,JobObjectBasicProcessIdList,list,(DWORD)buffer.size(),nullptr)) {
        for (DWORD i=0; i<list->NumberOfProcessIdsInList; ++i) {
            HANDLE process = OpenProcess(SYNCHRONIZE,FALSE,(DWORD)list->ProcessIdList[i]);
            if (process) { WaitForSingleObject(process,250); CloseHandle(process); }
        }
    }
    CloseHandle(job);
}

static ComPtr<ICoreWebView2Controller> controller;
static ComPtr<ICoreWebView2> web;
static ComPtr<ICoreWebView2Environment> environment;
static std::wstring document;
static int width, pixels;
static HRESULT stop() { PostQuitMessage(0); return S_OK; }
#define REQUIRE(call) if (FAILED(call)) { fprintf(stderr,"web view stopped at %d\n",__LINE__); return stop(); }

static HRESULT capture() {
    fprintf(stderr,"capture\n");
    ComPtr<IStream> stream;
    REQUIRE(CreateStreamOnHGlobal(nullptr,TRUE,&stream));
    REQUIRE(web->CapturePreview(COREWEBVIEW2_CAPTURE_PREVIEW_IMAGE_FORMAT_PNG,stream.Get(),
        Callback<ICoreWebView2CapturePreviewCompletedHandler>([stream](HRESULT result) -> HRESULT {
            STATSTG info{};
            REQUIRE(result);
            REQUIRE(stream->Stat(&info,STATFLAG_NONAME));
            if (info.cbSize.QuadPart > 16*1024*1024) return stop();
            REQUIRE(stream->Seek({},STREAM_SEEK_SET,nullptr));
            std::vector<BYTE> bytes(info.cbSize.LowPart);
            ULONG read = 0;
            REQUIRE(stream->Read(bytes.data(),info.cbSize.LowPart,&read));
            DWORD written;
            WriteFile(GetStdHandle(STD_OUTPUT_HANDLE),bytes.data(),read,&written,nullptr);
            return stop();
        }).Get()));
    return S_OK;
}

static HRESULT configure(HRESULT result, ICoreWebView2Controller *created) {
    if (FAILED(result) || !created) return stop();
    controller = created;
    REQUIRE(controller->get_CoreWebView2(&web));
    ComPtr<ICoreWebView2Controller3> scale;
    REQUIRE(controller.As(&scale));
    REQUIRE(scale->put_ShouldDetectMonitorScaleChanges(FALSE));
    REQUIRE(scale->put_RasterizationScale(1));
    REQUIRE(scale->put_DefaultBackgroundColor({0,0,0,0}));
    REQUIRE(controller->put_Bounds({0,0,pixels,32}));
    REQUIRE(controller->put_IsVisible(TRUE));
    ComPtr<ICoreWebView2Settings> settings;
    REQUIRE(web->get_Settings(&settings));
    ComPtr<ICoreWebView2Settings8> privacy;
    REQUIRE(settings.As(&privacy));
    REQUIRE(privacy->put_IsReputationCheckingRequired(FALSE));
    REQUIRE(privacy->put_IsPasswordAutosaveEnabled(FALSE));
    REQUIRE(privacy->put_IsGeneralAutofillEnabled(FALSE));
    REQUIRE(settings->put_AreHostObjectsAllowed(FALSE));
    REQUIRE(settings->put_IsWebMessageEnabled(FALSE));
    REQUIRE(settings->put_AreDefaultScriptDialogsEnabled(FALSE));
    REQUIRE(settings->put_AreDevToolsEnabled(FALSE));
    EventRegistrationToken token{};
    REQUIRE(web->add_PermissionRequested(Callback<ICoreWebView2PermissionRequestedEventHandler>(
        [](auto *, ICoreWebView2PermissionRequestedEventArgs *args) { return args->put_State(COREWEBVIEW2_PERMISSION_STATE_DENY); }).Get(),&token));
    REQUIRE(web->add_NewWindowRequested(Callback<ICoreWebView2NewWindowRequestedEventHandler>(
        [](auto *, ICoreWebView2NewWindowRequestedEventArgs *args) { return args->put_Handled(TRUE); }).Get(),&token));
    ComPtr<ICoreWebView2_22> modern;
    REQUIRE(web.As(&modern));
    REQUIRE(modern->add_DownloadStarting(Callback<ICoreWebView2DownloadStartingEventHandler>(
        [](auto *, ICoreWebView2DownloadStartingEventArgs *args) { args->put_Handled(TRUE); return args->put_Cancel(TRUE); }).Get(),&token));
    for (auto filter : {L"http:*",L"https:*",L"file:*",L"ws:*",L"wss:*",L"ftp:*"}) {
        REQUIRE(modern->AddWebResourceRequestedFilterWithRequestSourceKinds(filter,COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL,COREWEBVIEW2_WEB_RESOURCE_REQUEST_SOURCE_KINDS_ALL));
    }
    REQUIRE(web->add_WebResourceRequested(Callback<ICoreWebView2WebResourceRequestedEventHandler>(
        [](auto *, ICoreWebView2WebResourceRequestedEventArgs *args) -> HRESULT {
            ComPtr<ICoreWebView2WebResourceResponse> response;
            REQUIRE(environment->CreateWebResourceResponse(nullptr,403,L"Offline",L"",&response));
            return args->put_Response(response.Get());
        }).Get(),&token));
    REQUIRE(web->add_NavigationStarting(Callback<ICoreWebView2NavigationStartingEventHandler>(
        [](auto *, ICoreWebView2NavigationStartingEventArgs *args) -> HRESULT {
            LPWSTR url = nullptr;
            REQUIRE(args->get_Uri(&url));
            bool local = !wcscmp(url,L"about:blank") || !wcsncmp(url,L"data:text/html",14);
            fprintf(stderr,"local navigation: %d\n", local);
            CoTaskMemFree(url);
            return args->put_Cancel(!local);
        }).Get(),&token));
    REQUIRE(web->add_DocumentTitleChanged(Callback<ICoreWebView2DocumentTitleChangedEventHandler>(
        [](auto *, IUnknown *) -> HRESULT {
            LPWSTR title = nullptr;
            REQUIRE(web->get_DocumentTitle(&title));
            int h = 0;
            swscanf_s(title,L"ready:%d",&h);
            fprintf(stderr,"layout %d\n",h);
            CoTaskMemFree(title);
            if (h < 1 || h > 4000) return S_OK;
            int height = (h*pixels+width-1)/width;
            if (height > 16000 || height*pixels > 8388608) return stop();
            REQUIRE(controller->put_Bounds({0,0,pixels,height}));
            // Synchronize with the new layout before requesting pixels.
            REQUIRE(web->ExecuteScript(L"document.body.offsetHeight",Callback<ICoreWebView2ExecuteScriptCompletedHandler>(
                [](HRESULT hr,LPCWSTR) { return SUCCEEDED(hr) ? capture() : stop(); }).Get()));
            return S_OK;
        }).Get(),&token));
    fprintf(stderr,"loading\n");
    REQUIRE(web->NavigateToString(document.c_str()));
    return S_OK;
}

extern "C" void snapshot(const char *html, int css, int physical) {
    width = css; pixels = physical;
    if (FAILED(CoInitializeEx(nullptr,COINIT_APARTMENTTHREADED))) return;
    int n = MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,html,-1,nullptr,0);
    if (!n) return;
    document.resize(n);
    MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,html,-1,document.data(),n);
    HWND host = CreateWindowExW(WS_EX_TOOLWINDOW|WS_EX_NOACTIVATE,L"STATIC",nullptr,WS_POPUP,0,0,pixels,32,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
    if (!host) return;
    auto options = Make<CoreWebView2EnvironmentOptions>();
    if (FAILED(options->put_IsCustomCrashReportingEnabled(TRUE)) || FAILED(options->put_AdditionalBrowserArguments(
        L"--disable-background-networking --disable-component-update --disable-sync --disable-domain-reliability --dns-prefetch-disable --no-first-run --disable-gpu --disable-background-timer-throttling --disable-renderer-backgrounding --disable-features=CalculateNativeWinOcclusion,OptimizationHints --js-flags=--max-old-space-size=64"))) return;
    wchar_t folder[32768];
    if (!GetCurrentDirectoryW(32768,folder)) return;
    HRESULT started = CreateCoreWebView2EnvironmentWithOptions(nullptr,folder,options.Get(),
        Callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>([host](HRESULT hr,ICoreWebView2Environment *env) -> HRESULT {
            if (FAILED(hr) || !env) return stop();
            environment = env;
            ComPtr<ICoreWebView2Environment10> modern;
            REQUIRE(environment.As(&modern));
            ComPtr<ICoreWebView2ControllerOptions> profile;
            REQUIRE(modern->CreateCoreWebView2ControllerOptions(&profile));
            REQUIRE(profile->put_IsInPrivateModeEnabled(TRUE));
            REQUIRE(modern->CreateCoreWebView2ControllerWithOptions(host,profile.Get(),Callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(configure).Get()));
            return S_OK;
        }).Get());
    MSG message;
    if (SUCCEEDED(started)) while (GetMessageW(&message,nullptr,0,0)>0) {
        TranslateMessage(&message); DispatchMessageW(&message);
    }
    if (controller) controller->Close();
    web.Reset(); controller.Reset(); environment.Reset(); DestroyWindow(host); CoUninitialize();
}
