#include "fake.h"
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

const char *fake_elements, *fake_question, *fake_receipt;
int fake_broken_reads, fake_question_after, fake_taps_to_allow;
int fake_open_contexts, fake_open_names, fake_open_devices, fake_dead_uses;
int fake_read_ms, fake_empty_app_lists, fake_breaks_after_tap;
static char record[8192];
static uint8_t const *flag;
static int asking, reads_since_paste, pasted;

// Every handle that was ever given out. Memory is never handed back, so a freed handle can't come to life again.
static struct { void *handle; bool alive; } handles[4096];
static int handle_count;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static void *born(int *open) {
    pthread_mutex_lock(&lock);
    void *handle = malloc(1);
    handles[handle_count].handle = handle; handles[handle_count++].alive = true; ++*open;
    pthread_mutex_unlock(&lock);
    return handle;
}
static void touch(const void *handle, bool ends) {
    pthread_mutex_lock(&lock);
    for (int i = 0; i < handle_count; i++) if (handles[i].handle == handle) {
        if (!handles[i].alive) fake_dead_uses++;
        if (ends) handles[i].alive = false;
    }
    pthread_mutex_unlock(&lock);
}
static void use(const void *handle) { touch(handle, false); }

static char *copy(const char *text) { return text ? strdup(text) : NULL; }
static char *note(const char *what) {
    if (flag && *flag) return copy("{\"ok\":false,\"error\":\"stopped: told to stop\"}");
    strncat(record, what, sizeof record - strlen(record) - 2);
    strcat(record, "\n");
    return copy(fake_receipt);
}
const char *fake_log(void) { return record; }
void fake_reset(void) {
    record[0] = 0; flag = NULL; asking = reads_since_paste = pasted = 0;
    fake_elements = "{\"ok\":false,\"reason\":\"nothing set up\"}"; fake_question = NULL; fake_receipt = "{\"ok\":true,\"ms\":1}";
    fake_broken_reads = 0; fake_question_after = -1; fake_taps_to_allow = 1;
    fake_dead_uses = handle_count = 0;
    fake_read_ms = fake_empty_app_lists = fake_breaks_after_tap = 0;
}
RRDevice *fake_device(void) { return born(&fake_open_devices); }

void rr_device_close(RRDevice *d) { fake_open_devices--; touch(d, true); }
void rr_device_stop_at(RRDevice *d, const uint8_t *f) { use(d); flag = f; }
void rr_flag_raise(uint8_t *f) { *f = 1; }
void rr_flag_lower(uint8_t *f) { *f = 0; }
void rr_device_bare_inputs(RRDevice *d, bool bare) { use(d); (void)bare; }
bool flight_warm(RRDevice *d) { use(d); return true; }

char *rr_device_tap(RRDevice *d, double x, double y) {
    use(d);
    char line[64];
    snprintf(line, sizeof line, "tap %.2f %.2f", x, y);
    if (asking && --fake_taps_to_allow <= 0) { asking = pasted = 0; }
    if (fake_breaks_after_tap) fake_broken_reads = 1000000;
    return note(line);
}
char *rr_device_swipe(RRDevice *d, double a, double b, double x, double y, uint32_t ms) {
    use(d);
    char line[96];
    snprintf(line, sizeof line, "swipe %.2f %.2f %.2f %.2f %u", a, b, x, y, ms);
    // Like the real one, a drag takes its time and looks at the flag before every sample.
    for (uint32_t t = 0; t < ms && !(flag && *flag); t += 5) usleep(5000);
    return note(line);
}
char *rr_device_type(RRDevice *d, const char *text) { use(d); return note(text[0] == '\n' ? "return" : text[0] == 8 ? "delete" : text); }
char *rr_device_paste(RRDevice *d, const char *text) {
    use(d);
    char line[512];
    snprintf(line, sizeof line, "paste %s", text);
    pasted = 1; reads_since_paste = 0;
    return note(line);
}
char *rr_device_button(RRDevice *d, const char *name) { use(d); return note(name); }
char *rr_device_activate(RRDevice *d, const char *bundle) { use(d); char line[300]; snprintf(line, sizeof line, "open %s", bundle); return note(line); }
char *phone_select_all(RRDevice *d) { use(d); return note("select all"); }

FlightContext *flight_context_new(void) { return born(&fake_open_contexts); }
void flight_context_free(FlightContext *c) { fake_open_contexts--; touch(c, true); }
char *phone_elements_read(FlightContext *c, RRDevice *d, int32_t springboard, uint32_t limit, uint32_t ms) {
    use(c); use(d); (void)springboard; (void)limit; (void)ms;
    if (fake_read_ms) usleep(1000 * (useconds_t)fake_read_ms);
    if (flag && *flag) return copy("{\"ok\":false,\"reason\":\"stopped\"}");
    if (fake_broken_reads > 0) { fake_broken_reads--; return copy("{\"ok\":false,\"reason\":\"ax-closed\"}"); }
    if (pasted && fake_question_after >= 0 && reads_since_paste++ >= fake_question_after) asking = 1;
    return copy(asking ? fake_question : fake_elements);
}
uint8_t *phone_screenshot_read(RRDevice *d, uint32_t ms, size_t *length) { use(d); (void)ms; *length = 3; uint8_t *b = malloc(3); memcpy(b, "png", 3); return b; }
FlightNames *flight_names_new(void) { return born(&fake_open_names); }
void flight_names_free(FlightNames *n) { fake_open_names--; touch(n, true); }
char *phone_apps_list(FlightNames *n, RRDevice *d) { use(n); use(d); if (fake_empty_app_lists > 0) { fake_empty_app_lists--; return NULL; } return copy("[{\"id\":\"com.apple.mobilenotes\",\"name\":\"备忘录\"}]"); }
char *phone_app_of(FlightNames *n, RRDevice *d, int32_t pid) { use(n); use(d); return pid == 812 ? copy("com.apple.mobilenotes") : NULL; }
int32_t phone_springboard(RRDevice *d) { use(d); return 60; }
void rr_string_free(char *s) { free(s); }
void rr_bytes_free(uint8_t *b, size_t n) { (void)n; free(b); }
