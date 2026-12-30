#include <webkit2/webkit2.h>
#include <stdio.h>
#include "rules.h"

static int width, pixels, height;
static const char *document;
static GtkWidget *window;

static gboolean deny(WebKitWebView *view, WebKitPermissionRequest *request, gpointer data) {
    webkit_permission_request_deny(request);
    return TRUE;
}
static gboolean quiet(WebKitWebView *view, WebKitScriptDialog *dialog, gpointer data) { return TRUE; }
static void cancel(WebKitWebContext *context, WebKitDownload *download, gpointer data) {
    webkit_download_cancel(download);
}
static gboolean policy(WebKitWebView *view, WebKitPolicyDecision *decision, WebKitPolicyDecisionType type, gpointer data) {
    if (type == WEBKIT_POLICY_DECISION_TYPE_NAVIGATION_ACTION) {
        WebKitNavigationAction *action = webkit_navigation_policy_decision_get_navigation_action(WEBKIT_NAVIGATION_POLICY_DECISION(decision));
        const char *uri = webkit_uri_request_get_uri(webkit_navigation_action_get_request(action));
        if (!g_strcmp0(uri,"about:blank") || !g_strcmp0(uri,"about:srcdoc")) return FALSE;
    } else if (type == WEBKIT_POLICY_DECISION_TYPE_RESPONSE &&
               webkit_response_policy_decision_is_mime_type_supported(WEBKIT_RESPONSE_POLICY_DECISION(decision))) return FALSE;
    webkit_policy_decision_ignore(decision);
    return TRUE;
}
static cairo_status_t output(void *unused, const unsigned char *bytes, unsigned int count) {
    return fwrite(bytes,1,count,stdout) == count ? CAIRO_STATUS_SUCCESS : CAIRO_STATUS_WRITE_ERROR;
}
static void finish_picture(GObject *view, GAsyncResult *result, gpointer data) {
    cairo_surface_t *image = webkit_web_view_get_snapshot_finish(WEBKIT_WEB_VIEW(view),result,NULL);
    if (image) {
        if (cairo_image_surface_get_width(image) == pixels && cairo_image_surface_get_height(image) == height)
            cairo_surface_write_to_png_stream(image,output,NULL);
        cairo_surface_destroy(image);
    }
    gtk_main_quit();
}
static gboolean painted(GtkWidget *view, GdkFrameClock *clock, gpointer data) {
    if (gtk_widget_get_allocated_height(view) != height) return G_SOURCE_CONTINUE;
    webkit_web_view_get_snapshot(WEBKIT_WEB_VIEW(view), WEBKIT_SNAPSHOT_REGION_VISIBLE,
        WEBKIT_SNAPSHOT_OPTIONS_TRANSPARENT_BACKGROUND,NULL,finish_picture,NULL);
    return G_SOURCE_REMOVE;
}
static void title(WebKitWebView *view, GParamSpec *spec, gpointer data) {
    int h;
    const char *value = webkit_web_view_get_title(view);
    if (height || !value || sscanf(value,"ready:%d",&h) != 1) return;
    if (h < 1 || h > 4000) { gtk_main_quit(); return; }
    height = (h * pixels + width - 1) / width;
    if (height > 16000 || height * pixels > 8388608) { gtk_main_quit(); return; }
    gtk_widget_set_size_request(GTK_WIDGET(view),pixels,height);
    gtk_window_resize(GTK_WINDOW(window),pixels,height);
    gtk_widget_add_tick_callback(GTK_WIDGET(view),painted,NULL,NULL);
}
static void filtered(GObject *store, GAsyncResult *result, gpointer data) {
    WebKitUserContentFilter *filter = webkit_user_content_filter_store_save_finish(WEBKIT_USER_CONTENT_FILTER_STORE(store),result,NULL);
    if (!filter) { gtk_main_quit(); return; }
    WebKitWebView *view = WEBKIT_WEB_VIEW(data);
    webkit_user_content_manager_add_filter(webkit_web_view_get_user_content_manager(view),filter);
    webkit_user_content_filter_unref(filter);
    webkit_web_view_load_html(view,document,NULL);
}
void snapshot(const char *html, int css, int physical) {
    document = html; width = css; pixels = physical;
    g_setenv("GDK_SCALE","1",TRUE);
    if (!gtk_init_check(NULL,NULL)) return;
    WebKitMemoryPressureSettings *memory = webkit_memory_pressure_settings_new();
    webkit_memory_pressure_settings_set_memory_limit(memory,384);
    webkit_memory_pressure_settings_set_kill_threshold(memory,1.0);
    webkit_memory_pressure_settings_set_poll_interval(memory,0.05);
    WebKitWebsiteDataManager *manager = webkit_website_data_manager_new_ephemeral();
    WebKitWebContext *context = g_object_new(WEBKIT_TYPE_WEB_CONTEXT,"website-data-manager",manager,
                                             "memory-pressure-settings",memory,NULL);
    g_object_unref(manager);
    webkit_memory_pressure_settings_free(memory);
    webkit_web_context_set_sandbox_enabled(context,TRUE);
    webkit_cookie_manager_set_accept_policy(webkit_web_context_get_cookie_manager(context),WEBKIT_COOKIE_POLICY_ACCEPT_NEVER);
    g_signal_connect(context,"download-started",G_CALLBACK(cancel),NULL);
    GtkWidget *view = webkit_web_view_new_with_context(context);
    WebKitSettings *settings = webkit_web_view_get_settings(WEBKIT_WEB_VIEW(view));
    webkit_settings_set_enable_html5_local_storage(settings,FALSE);
    webkit_settings_set_allow_file_access_from_file_urls(settings,FALSE);
    webkit_settings_set_allow_universal_access_from_file_urls(settings,FALSE);
    webkit_settings_set_enable_media_stream(settings,FALSE);
    webkit_settings_set_hardware_acceleration_policy(settings,WEBKIT_HARDWARE_ACCELERATION_POLICY_NEVER);
    if (g_object_class_find_property(G_OBJECT_GET_CLASS(settings),"enable-webrtc"))
        g_object_set(settings,"enable-webrtc",FALSE,NULL);
    g_signal_connect(view,"permission-request",G_CALLBACK(deny),NULL);
    g_signal_connect(view,"decide-policy",G_CALLBACK(policy),NULL);
    g_signal_connect(view,"script-dialog",G_CALLBACK(quiet),NULL);
    g_signal_connect(view,"notify::title",G_CALLBACK(title),NULL);
    window = gtk_offscreen_window_new();
    gtk_widget_set_size_request(view,pixels,1);
    gtk_container_add(GTK_CONTAINER(window),view);
    gtk_widget_show_all(window);
    WebKitUserContentFilterStore *store = webkit_user_content_filter_store_new(g_get_home_dir());
    const char rules[] = OFFLINE;
    GBytes *bytes = g_bytes_new(rules,sizeof rules-1);
    webkit_user_content_filter_store_save(store,"offline",bytes,NULL,filtered,view);
    g_bytes_unref(bytes);
    gtk_main();
    gtk_widget_destroy(window);
    g_object_unref(context);
    g_object_unref(store);
}
