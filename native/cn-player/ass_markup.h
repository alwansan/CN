#ifndef CN_ASS_MARKUP_H
#define CN_ASS_MARKUP_H

#include <ctype.h>
#include <string.h>
#include <strings.h>

/* Some SRT-to-ASS encoders leave HTML font tags in otherwise valid ASS. */
static const char *cn_ass_font_tag_end(const char *start)
{
    const char *p = start + 1;
    int closing = *p == '/';
    if (closing)
        p++;
    if (strncasecmp(p, "font", 4) != 0)
        return NULL;
    p += 4;
    if (*p != '>' && *p != '/' && !isspace((unsigned char)*p))
        return NULL;
    if (!closing && *p == '/')
        return p[1] == '>' ? p + 2 : NULL;

    char quote = 0;
    for (; *p; p++) {
        if (*p == '\r' || *p == '\n' || *p == '{' || *p == '<')
            break;
        if (closing && *p != '>' && !isspace((unsigned char)*p))
            break;
        if (quote) {
            if (*p == quote)
                quote = 0;
        } else if (*p == '\'' || *p == '"') {
            quote = *p;
        } else if (*p == '>') {
            return p + 1;
        }
    }
    return NULL;
}

static void cn_ass_strip_font_tags(char *text)
{
    if (!text || !strchr(text, '<'))
        return;
    char *out = text;
    int in_override = 0;
    for (const char *p = text; *p;) {
        if (*p == '{')
            in_override = 1;
        else if (*p == '}')
            in_override = 0;
        if (*p == '<' && !in_override) {
            const char *end = cn_ass_font_tag_end(p);
            if (end) {
                p = end;
                continue;
            }
        }
        *out++ = *p++;
    }
    *out = '\0';
}

static void cn_ass_clean_new_events(ASS_Track *track, int first)
{
    for (int i = first; i < track->n_events; i++)
        cn_ass_strip_font_tags(track->events[i].Text);
}

#endif
