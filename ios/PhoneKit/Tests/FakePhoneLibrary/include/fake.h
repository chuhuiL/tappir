#ifndef FAKE_H
#define FAKE_H
#include <stdbool.h>
#include <stdint.h>
#include "phonelink.h"

// A stand-in for the native library. One phone, set up by the test through these variables.
extern const char *fake_elements;      // the next answers of phone_elements_read
extern const char *fake_question;      // what it answers while iOS asks about a paste
extern int fake_broken_reads;          // so many reads fail first
extern int fake_question_after;        // the question appears after so many reads; -1 never
extern int fake_taps_to_allow;         // so many taps until the question goes away
extern const char *fake_receipt;       // the receipt of every input
extern int fake_open_contexts, fake_open_names, fake_open_devices;
const char *fake_log(void);            // every input, one per line
void fake_reset(void);
RRDevice *fake_device(void);
#endif
