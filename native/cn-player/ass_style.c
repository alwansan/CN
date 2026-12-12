// CN bridge for the public libass style API exposed by Nuvio's bundled libasskt.
#include <ass.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>

JNIEXPORT jboolean JNICALL
Java_com_nuvio_app_features_player_CinemanaAssStyle_applyNative(
    JNIEnv *env, jobject self, jobject renderer, jstring family, jboolean override,
    jint text, jint outline, jint background, jboolean bold, jdouble border,
    jdouble shadow, jdouble line_position, jdouble line_spacing, jboolean box)
{
    (void) self;
    // The Kotlin caller holds Ass's renderer lock. nativeRender is a pinned
    // field of the shipped AAR, kept explicitly in the Android shrinker rules.
    jclass renderer_class = (*env)->GetObjectClass(env, renderer);
    jfieldID handle = (*env)->GetFieldID(env, renderer_class, "nativeRender", "J");
    if (!handle) {
        (*env)->ExceptionClear(env);
        return JNI_FALSE;
    }
    ASS_Renderer *ass = (ASS_Renderer *) (intptr_t) (*env)->GetLongField(env, renderer, handle);
    if (!ass) return JNI_FALSE;

    void *lib = dlopen("libasskt.so", RTLD_NOW | RTLD_NOLOAD);
    if (!lib) return JNI_FALSE;
    int (*version)(void) = dlsym(lib, "ass_library_version");
    void (*set_style)(ASS_Renderer *, ASS_Style *) = dlsym(lib, "ass_set_selective_style_override");
    void (*set_bits)(ASS_Renderer *, int) = dlsym(lib, "ass_set_selective_style_override_enabled");
    void (*set_position)(ASS_Renderer *, double) = dlsym(lib, "ass_set_line_position");
    if (!version || (version() >> 20) != (LIBASS_VERSION >> 20) || !set_style || !set_bits || !set_position) {
        dlclose(lib);
        return JNI_FALSE;
    }

    int flags = ASS_OVERRIDE_BIT_SELECTIVE_FONT_SCALE;
    if (override) {
        const char *font = (*env)->GetStringUTFChars(env, family, NULL);
        if (!font) {
            dlclose(lib);
            return JNI_FALSE;
        }
        ASS_Style style = {0};
        style.Name = "";
        style.FontName = (char *) font;
        style.PrimaryColour = (uint32_t) text;
        style.SecondaryColour = (uint32_t) text;
        style.OutlineColour = (uint32_t) outline;
        style.BackColour = (uint32_t) background;
        style.Bold = bold;
        style.BorderStyle = box ? 4 : 1;
        style.Outline = border;
        style.Shadow = shadow;
        set_style(ass, &style);
        (*env)->ReleaseStringUTFChars(env, family, font);
        flags |= ASS_OVERRIDE_BIT_FONT_NAME | ASS_OVERRIDE_BIT_COLORS |
            ASS_OVERRIDE_BIT_BORDER | ASS_OVERRIDE_BIT_ATTRIBUTES;
    }
    // libass applies line position to unpositioned bottom dialogue, keeping
    // author-defined screen coordinates, motion, and drawing commands intact.
    set_position(ass, line_position);
    void (*set_spacing)(ASS_Renderer *, double) = dlsym(lib, "ass_set_line_spacing");
    if (set_spacing) set_spacing(ass, line_spacing);
    set_bits(ass, flags);
    dlclose(lib);
    return JNI_TRUE;
}

JNIEXPORT jbyteArray JNICALL
Java_com_nuvio_app_features_player_CinemanaAssStyle_currentTextNative(
    JNIEnv *env, jobject self, jlong track_handle, jlong position)
{
    (void) self;
    ASS_Track *track = (ASS_Track *) (intptr_t) track_handle;
    if (!track || position < 0) return NULL;
    unsigned char result[8192];
    size_t used = 0;
    for (int i = 0; i < track->n_events; i++) {
        ASS_Event *event = &track->events[i];
        if (!event->Text || position < event->Start || position - event->Start >= event->Duration) continue;
        const char *style = NULL;
        if (event->Style >= 0 && event->Style < track->n_styles) style = track->styles[event->Style].Name;
        size_t style_length = style ? strcspn(style, "\t\r\n") : 0;
        size_t length = strlen(event->Text);
        if (length == 0 || length + style_length + 2 > sizeof(result) - used) continue;
        if (used > 0) result[used++] = '\n';
        if (style_length > 0) {
            memcpy(result + used, style, style_length);
            used += style_length;
        }
        result[used++] = '\t';
        memcpy(result + used, event->Text, length);
        used += length;
    }
    if (used == 0) return NULL;
    jbyteArray bytes = (*env)->NewByteArray(env, (jsize) used);
    if (bytes) (*env)->SetByteArrayRegion(env, bytes, 0, (jsize) used, (const jbyte *) result);
    return bytes;
}
