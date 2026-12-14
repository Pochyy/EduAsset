package edu.cit.eduasset.turnover;

/** One row of {@code GET /machine-slots}. The lab is the machine's own; a slot has none itself. */
public record MachineSlotDto(String id, String machineId, String slotName, String labId) {
}
