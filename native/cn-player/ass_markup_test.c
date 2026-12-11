#include <assert.h>
#include <ass/ass.h>

#include "ass_markup.h"

int main(void)
{
    char marked[] = "{\\an7\\pos(32,28)}"
        "{\\c&Hffffff&}</font>{\\c&Hffffff&}"
        "<FONT face='A > B' color=\"#fff\">نص، عربي</Font >\\Nثانٍ<font /> <i>Italic</i>";
    char untouched[] = "{\\fn<font>}Name\\N2 < 4 > 1 <literal> "
        "<font-awesome> <font/path> </font name> <font color='never closed>";
    char clean[] = "<font> Earlier";
    ASS_Event events[] = {
        {.Text = clean},
        {.Text = marked, .Start = 32740, .Duration = 3460, .Layer = 2},
        {.Text = untouched},
    };
    ASS_Track track = {.events = events, .n_events = 3};
    cn_ass_clean_new_events(&track, 1);
    const char *expected = "{\\an7\\pos(32,28)}{\\c&Hffffff&}{\\c&Hffffff&}نص، عربي\\Nثانٍ <i>Italic</i>";
    assert(strcmp(marked, expected) == 0);
    assert(strcmp(untouched, "{\\fn<font>}Name\\N2 < 4 > 1 <literal> "
                             "<font-awesome> <font/path> </font name> <font color='never closed>") == 0);
    assert(strcmp(clean, "<font> Earlier") == 0);
    assert(events[1].Start == 32740 && events[1].Duration == 3460 && events[1].Layer == 2);
    cn_ass_clean_new_events(&track, 1);
    assert(strcmp(marked, expected) == 0);
}
