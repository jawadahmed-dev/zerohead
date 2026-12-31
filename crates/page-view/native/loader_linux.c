#include <gtk/gtk.h>
#include <string.h>
#include "loader.h"

static cairo_surface_t *icon;
static gboolean moves = TRUE;
static gint64 begun;
static struct { const unsigned char *at; int left; } source;

static cairo_status_t take(void *unused, unsigned char *into, unsigned int count) {
    if ((int)count > source.left) return CAIRO_STATUS_READ_ERROR;
    memcpy(into, source.at, count);
    source.at += count;
    source.left -= count;
    return CAIRO_STATUS_SUCCESS;
}
static void colour(cairo_t *pen, int rgb, double alpha) {
    cairo_set_source_rgba(pen, (rgb >> 16 & 255) / 255.0, (rgb >> 8 & 255) / 255.0, (rgb & 255) / 255.0, alpha);
}
static gboolean paint(GtkWidget *window, cairo_t *pen, gpointer data) {
    const double r = LOADER_ROUND, s = LOADER_SIDE;
    cairo_set_operator(pen, CAIRO_OPERATOR_SOURCE);
    cairo_set_source_rgba(pen, 0, 0, 0, 0);
    cairo_paint(pen);
    cairo_set_operator(pen, CAIRO_OPERATOR_OVER);
    cairo_arc(pen, s - r, r, r, -G_PI / 2, 0);
    cairo_arc(pen, s - r, s - r, r, 0, G_PI / 2);
    cairo_arc(pen, r, s - r, r, G_PI / 2, G_PI);
    cairo_arc(pen, r, r, r, G_PI, 1.5 * G_PI);
    cairo_close_path(pen);
    colour(pen, LOADER_PAGE, 1);
    cairo_fill(pen);
    if (cairo_surface_status(icon) == CAIRO_STATUS_SUCCESS) {
        double by = (double)LOADER_ICON / cairo_image_surface_get_width(icon);
        cairo_save(pen);
        cairo_translate(pen, (LOADER_SIDE - LOADER_ICON) / 2.0, LOADER_ICON_TOP);
        cairo_scale(pen, by, by);
        cairo_set_source_surface(pen, icon, 0, 0);
        cairo_paint(pen);
        cairo_restore(pen);
    }
    PangoLayout *words = gtk_widget_create_pango_layout(window, LOADER_WORDS);
    PangoFontDescription *font = pango_font_description_from_string("Sans");
    pango_font_description_set_absolute_size(font, 15 * PANGO_SCALE);
    pango_layout_set_font_description(words, font);
    int width;
    pango_layout_get_pixel_size(words, &width, NULL);
    colour(pen, LOADER_TEXT, 1);
    cairo_move_to(pen, (LOADER_SIDE - width) / 2.0, LOADER_WORDS_TOP);
    pango_cairo_show_layout(pen, words);
    pango_font_description_free(font);
    g_object_unref(words);
    double seconds = (g_get_monotonic_time() - begun) / 1e6;
    for (int dot = 0; dot < LOADER_DOTS; dot++) {
        colour(pen, LOADER_WATER, loader_dot(dot, seconds, !moves));
        cairo_rectangle(pen, loader_dot_left(dot), LOADER_DOTS_TOP, LOADER_DOT, LOADER_DOT);
        cairo_fill(pen);
    }
    return TRUE;
}
static gboolean again(gpointer window) {
    gtk_widget_queue_draw(GTK_WIDGET(window));
    return G_SOURCE_CONTINUE;
}

void loader(const unsigned char *png, int length) {
    if (!gtk_init_check(NULL, NULL)) return;
    source.at = png;
    source.left = length;
    icon = cairo_image_surface_create_from_png_stream(take, NULL);
    g_object_get(gtk_settings_get_default(), "gtk-enable-animations", &moves, NULL);
    begun = g_get_monotonic_time();
    GtkWidget *window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(window), LOADER_WORDS);
    gtk_window_set_decorated(GTK_WINDOW(window), FALSE);
    gtk_window_set_resizable(GTK_WINDOW(window), FALSE);
    gtk_window_set_type_hint(GTK_WINDOW(window), GDK_WINDOW_TYPE_HINT_SPLASHSCREEN);
    gtk_window_set_position(GTK_WINDOW(window), GTK_WIN_POS_CENTER_ALWAYS);
    gtk_widget_set_size_request(window, LOADER_SIDE, LOADER_SIDE);
    gtk_widget_set_app_paintable(window, TRUE);
    GdkVisual *clear = gdk_screen_get_rgba_visual(gtk_widget_get_screen(window));
    if (clear) gtk_widget_set_visual(window, clear);
    g_signal_connect(window, "draw", G_CALLBACK(paint), NULL);
    g_signal_connect(window, "destroy", G_CALLBACK(gtk_main_quit), NULL);
    gtk_widget_show_all(window);
    if (moves) g_timeout_add(33, again, window);
    gtk_main();
}
