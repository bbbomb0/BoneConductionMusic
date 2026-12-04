# PCM shared-memory protocol v2

## Wire layout

The producer and native consumer share an app-private mapped file. Each ring has 32 2048-byte slots (64 KiB total). A slot contains a 24-byte little-endian header and up to 1920 bytes of mono S16 PCM:

| Offset | Size | Field |
|---:|---:|---|
| 0 | 4 | `SDS2` magic |
| 4 | 4 | payload byte count |
| 8 | 8 | slot generation |
| 16 | 8 | monotonic queue-entry timestamp in nanoseconds |
| 24 | up to 1920 | PCM bytes |

The writer sends the 64-bit generation through the existing stdin pipe as a doorbell. The pipe wakes the consumer without polling. The doorbell identifies one exact slot generation, not only a ring index.

## Commit and read protocol

The producer first writes a generation that cannot equal the new generation, issues a full fence, then writes magic, length, timestamp and payload. On API 33 and later it publishes the complete slot with a little-endian ByteBuffer VarHandle release store. The native reader uses an acquire load, requires an exact match with the doorbell, copies the slot payload, then acquire-loads the generation again. If it changed during the copy, the packet is discarded.

This prevents a delayed doorbell from silently selecting a later reuse of the same slot. A mismatch increments `overwritten_doorbells`; the reader marks recovery and discards any incomplete output period assembled before the gap. The next fresh packet follows the existing age limit and fade-in path. No PCM driver query is added.

The app uses framed-v1 if API 33 release-store support or the mapped file is unavailable. The route script, app, and native asset must use the same protocol version; an old shm-v1 consumer cannot read the v2 header.

## Counts and limits

- `overwritten_doorbells`: stale doorbell count, separate from xrun and frame counts
- `discarded_frames`: packets removed by the native freshness policy
- `resyncs`: transitions into packet recovery
- `recovered_xruns`: the tinyalsa getter's reported count

The shared mapping still has producer/consumer memory copies: the DSP output is copied to the bounded Java writer block, into the mapping, and by the native consumer into its PCM write buffer. `shm-v2` avoids sending the PCM payload through the process pipe and detects slot generations; it is not an end-to-end zero-copy path.

The timestamp originates when a processed block enters `PcmPipe`, after `AudioRecord.read()` and DSP. It measures age from that queue boundary, not the full capture-to-actuator delay. Physical motor response remains unmeasured unless a separate sensor or user acceptance record is supplied.
