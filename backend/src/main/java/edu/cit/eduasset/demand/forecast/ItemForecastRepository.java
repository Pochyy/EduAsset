package edu.cit.eduasset.demand.forecast;

import org.springframework.data.jpa.repository.JpaRepository;

interface ItemForecastRepository extends JpaRepository<ItemForecastEntity, String> {
}
