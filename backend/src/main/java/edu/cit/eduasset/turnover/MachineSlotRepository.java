package edu.cit.eduasset.turnover;

import org.springframework.data.jpa.repository.JpaRepository;

/** Read side of {@code machine_slots}; slots are never written by this module. */
interface MachineSlotRepository extends JpaRepository<MachineSlotEntity, String> {
}
