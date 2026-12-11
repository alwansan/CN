#ifndef CN_ASS_MARKUP_H
#define CN_ASS_MARKUP_H

#include <ctype.h>
#include <string.h>
#include <strings.h>

/* Some SRT-to-ASS encoders leave HTML formatting in otherwise valid ASS. Only
 * recognize subtitle tags, leaving angle-bracketed dialogue and ASS blocks alone. */
static const char *cn_ass_html_tag_end(const char *start)
{
    const char *p = start + 1;
    if (*p == '/')
        p++;
    const char *name = p;
    while ((*p >= 'a' && *p <= 'z') || (*p >= 'A' && *p <= 'Z'))
        p++;
    size_t length = p - name;
    if (*p != '>' && *p != '/' && !isspace((unsigned char)*p))
        return NULL;
    int font = length == 4 && strncasecmp(name, "font", 4) == 0;
    int emphasis = (length == 1 && strchr("bius", tolower((unsigned char)*name))) ||
        (length == 6 && strncasecmp(name, "strike", 6) == 0);
    if (!font && !emphasis)
        return NULL;

    char quote = 0;
    for (; *p && p - start < 512; p++) {
        if (*p == '\r' || *p == '\n' || *p == '{' || *p == '<')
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

static void cn_ass_strip_html(char *text)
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
            const char *end = cn_ass_html_tag_end(p);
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
        cn_ass_strip_html(track->events[i].Text);
}

#endif
