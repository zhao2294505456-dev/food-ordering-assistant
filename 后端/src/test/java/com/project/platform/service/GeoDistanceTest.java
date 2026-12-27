package com.project.platform.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GeoDistanceTest {

    @Test
    void samePointDistanceIsZero() {
        Double meters = GeoDistance.haversineMeters(39.9075, 116.3972, 39.9075, 116.3972);
        assertNotNull(meters);
        assertEquals(0.0, meters, 0.001);
    }

    @Test
    void nearbyPointsReturnKilometerLevelDistance() {
        // 天安门到北京站一带，直线距离约 2.6 公里，断言落在合理区间即可。
        Double meters = GeoDistance.haversineMeters(39.9075, 116.3972, 39.9025, 116.4275);
        assertNotNull(meters);
        assertTrue(meters > 2000 && meters < 3200, "distance meters = " + meters);
    }

    @Test
    void missingOrInvalidCoordinatesReturnNull() {
        assertNull(GeoDistance.haversineMeters(null, 116.3972, 39.9075, 116.3972));
        assertNull(GeoDistance.haversineMeters(999.0, 116.3972, 39.9075, 116.3972));
        assertNull(GeoDistance.haversineMeters(39.9075, -200.0, 39.9075, 116.3972));
    }

    @Test
    void coordinateRangeValidation() {
        assertTrue(GeoDistance.isValid(java.math.BigDecimal.valueOf(39.9), java.math.BigDecimal.valueOf(116.39)));
        assertFalse(GeoDistance.isValid(java.math.BigDecimal.valueOf(91), java.math.BigDecimal.valueOf(116.39)));
        assertFalse(GeoDistance.isValid(java.math.BigDecimal.valueOf(39.9), null));
    }
}
