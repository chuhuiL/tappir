// The functions of the native library (ios/Native) that the app uses. Declarations from PallavAg/mobile-dive,
// iOS/Native/{Context,Reach,Pair,Image}.h and iOS/App/Bridge.h, 761c0b7, Apache-2.0, and from its fork of
// mh-mobile/RoamRun, roamrun_device.h, MIT. The phone_* functions are from this project.
#ifndef PHONELINK_H
#define PHONELINK_H
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef struct RRDevice RRDevice;
typedef struct FlightContext FlightContext;
typedef struct FlightNames FlightNames;

// Where opening a link stopped and why. The numbers are explained in FlightOpening.swift.
typedef struct { int32_t stage; int32_t cause; uint32_t stage_ms; uint32_t total_ms; } FlightReach;
typedef struct { uint32_t tried; uint32_t silent; uint32_t unanswered; uint32_t total_ms; } FlightSweep;

RRDevice *flight_reach_open(uint16_t port, const uint8_t *pairing, size_t len, const uint8_t *stop, FlightReach *out);
uint16_t flight_reach_sweep(const uint16_t *skip, size_t skip_len, uint32_t limit_ms, const uint8_t *stop, FlightSweep *out);
void rr_device_close(RRDevice *);

// One byte that any thread may raise. A drag under way lifts the finger, and nothing after it is sent.
void rr_device_stop_at(RRDevice *, const uint8_t *flag);
void rr_flag_raise(uint8_t *flag);
void rr_flag_lower(uint8_t *flag);
// True: no screen stream is started for an input. The stream would silence the microphone.
void rr_device_bare_inputs(RRDevice *, bool);

// Inputs. Places are fractions of the lit screen. Each returns a receipt as JSON.
char *rr_device_tap(RRDevice *, double x, double y);
char *rr_device_swipe(RRDevice *, double x1, double y1, double x2, double y2, uint32_t duration_ms);
char *rr_device_type(RRDevice *, const char *text);
char *rr_device_paste(RRDevice *, const char *text);
char *rr_device_button(RRDevice *, const char *name);
char *rr_device_activate(RRDevice *, const char *bundle);
char *phone_select_all(RRDevice *);
bool flight_warm(RRDevice *);

// Reads. They run beside an input.
FlightContext *flight_context_new(void);
void flight_context_free(FlightContext *);
char *phone_elements_read(FlightContext *, RRDevice *, int32_t springboard, uint32_t limit, uint32_t timeout_ms);
uint8_t *phone_screenshot_read(RRDevice *, uint32_t timeout_ms, size_t *length);
FlightNames *flight_names_new(void);
void flight_names_free(FlightNames *);
char *phone_apps_list(FlightNames *, RRDevice *);
char *phone_app_of(FlightNames *, RRDevice *, int32_t pid);
int32_t phone_springboard(RRDevice *);

// 1: everything is there. 2: Apple's developer image is certainly missing. Anything else: unknown.
int32_t flight_image_probe(RRDevice *);

void rr_string_free(char *);
void rr_bytes_free(uint8_t *, size_t);

// Pairing this iPhone with itself. A returned error is opaque and has to be freed.
typedef struct FlightPairHost FlightPairHost;
typedef struct FlightPairRecord FlightPairRecord;
typedef struct FlightPairError FlightPairError;
FlightPairError *pairable_host_prepare(const char *name, const char *model, bool same_device, FlightPairHost **out_host,
                                       char **out_service, uint8_t **out_txt, uintptr_t *out_len, void *reserved);
FlightPairError *pairable_host_accept_fd(FlightPairHost *host, int32_t fd, void *reserved_cb, void *reserved_ctx,
                                         void *reserved_peer, FlightPairRecord **out_record);
FlightPairError *rp_pairing_file_to_bytes(const FlightPairRecord *record, uint8_t **out_bytes, uintptr_t *out_len);
void pairable_host_free(FlightPairHost *host);
void rp_pairing_file_free(FlightPairRecord *record);
void idevice_error_free(FlightPairError *error);
void idevice_string_free(char *string);
void idevice_data_free(uint8_t *bytes, uintptr_t len);
#endif
