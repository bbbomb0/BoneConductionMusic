#ifndef SOUNDENGINE_HAPTIC_STOP_PROTOCOL_H
#define SOUNDENGINE_HAPTIC_STOP_PROTOCOL_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
/* Read-only ELF evidence, never a HAL hook or an instruction patch. */
typedef struct {
    uint64_t handler_va, callback_va;
    uint32_t packet_bytes, opcode, status_byte, ack_bytes, status_field;
} haptic_stop_evidence;
int haptic_stop_protocol_probe(const uint8_t *data, size_t size, haptic_stop_evidence *out);
#ifdef __cplusplus
}
#endif
#endif
