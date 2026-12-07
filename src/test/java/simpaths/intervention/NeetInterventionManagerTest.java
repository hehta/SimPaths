package simpaths.intervention;

import microsim.data.MultiKeyCoefficientMap;
import microsim.engine.SimulationEngine;
import microsim.event.Event;
import microsim.event.EventQueue;
import microsim.statistics.regression.LinearRegression;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import simpaths.intervention.NeetInterventionManager.Processes;
import simpaths.intervention.NeetInterventionManager.YearState;
import simpaths.model.Person;
import simpaths.model.SimPathsModel;
import simpaths.model.enums.Country;
import simpaths.model.enums.Les_c4;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static simpaths.intervention.NeetInterventionManager.Module.ANCILLARY;
import static simpaths.intervention.NeetInterventionManager.Module.MAIN;
import static simpaths.intervention.NeetInterventionManager.classify;

class NeetInterventionManagerTest {

    private static final int T = 2026;

    private static YearState state(int year, boolean onBenefits, Les_c4 status) {
        return new YearState(year, onBenefits, status, status != Les_c4.Student && status != Les_c4.Retired);
    }

    private static final YearState UNEMPLOYED_ON_BENEFITS_T1 = state(T - 1, true, Les_c4.NotEmployed);
    private static final YearState UNEMPLOYED_ON_BENEFITS_T2 = state(T - 2, true, Les_c4.NotEmployed);

    @Test
    void mainNeedsBenefitsAndUnemploymentInBothYears() {
        assertEquals(MAIN, classify(T, 18, true, UNEMPLOYED_ON_BENEFITS_T1, UNEMPLOYED_ON_BENEFITS_T2));
        assertEquals(MAIN, classify(T, 24, true, UNEMPLOYED_ON_BENEFITS_T1, UNEMPLOYED_ON_BENEFITS_T2));
        assertNull(classify(T, 20, true, UNEMPLOYED_ON_BENEFITS_T1, state(T - 2, false, Les_c4.NotEmployed)));
    }

    @Test
    void ancillaryNeedsEmploymentThenUnemploymentAndIgnoresBenefitsAtTMinus2() {
        assertEquals(ANCILLARY, classify(T, 20, true, UNEMPLOYED_ON_BENEFITS_T1, state(T - 2, false, Les_c4.EmployedOrSelfEmployed)));
        assertEquals(ANCILLARY, classify(T, 20, true, UNEMPLOYED_ON_BENEFITS_T1, state(T - 2, true, Les_c4.EmployedOrSelfEmployed)));
    }

    @Test
    void notEligible() {
        assertNull(classify(T, 17, true, UNEMPLOYED_ON_BENEFITS_T1, UNEMPLOYED_ON_BENEFITS_T2));                                // too young
        assertNull(classify(T, 25, true, UNEMPLOYED_ON_BENEFITS_T1, UNEMPLOYED_ON_BENEFITS_T2));                                // too old
        assertNull(classify(T, 20, false, UNEMPLOYED_ON_BENEFITS_T1, UNEMPLOYED_ON_BENEFITS_T2));                               // not at risk of work now
        assertNull(classify(T, 20, true, state(T - 1, false, Les_c4.NotEmployed), UNEMPLOYED_ON_BENEFITS_T2));            // no benefits at t-1
        assertNull(classify(T, 20, true, state(T - 1, true, Les_c4.Student), UNEMPLOYED_ON_BENEFITS_T2));                 // student at t-1
        assertNull(classify(T, 20, true, state(T - 1, true, Les_c4.EmployedOrSelfEmployed), UNEMPLOYED_ON_BENEFITS_T2));  // employed at t-1
        assertNull(classify(T, 20, true, new YearState(T - 1, true, Les_c4.NotEmployed, false), UNEMPLOYED_ON_BENEFITS_T2)); // not at risk at t-1
        assertNull(classify(T, 20, true, UNEMPLOYED_ON_BENEFITS_T1, state(T - 2, true, Les_c4.Student)));                 // student at t-2
        assertNull(classify(T, 20, true, UNEMPLOYED_ON_BENEFITS_T1, state(T - 3, true, Les_c4.NotEmployed)));             // gap in history
        assertNull(classify(T, 20, true, UNEMPLOYED_ON_BENEFITS_T1, null));                                               // no t-2 record
    }

    @Test
    void configArgIsReadAndStrippedForSingleRun() {
        String[] args = {"-g", "false", "-config", "neet.yml", "-Run"};
        assertEquals("neet.yml", NeetLauncher.configArg(args));
        assertNull(NeetLauncher.configArg(new String[]{"-g", "false"}));
        assertArrayEquals(new String[]{"-g", "false", "-Run"}, NeetLauncher.withoutConfigArg(args));
    }

    // Also proves every reflective target in Internals still exists in SimPaths and JAS-mine.
    @Test
    void insertsItsEventsAroundTheRealSimPathsSchedule() {
        SimPathsModel model = new SimPathsModel(Country.UK, 2019);
        SimulationEngine engine = Mockito.mock(SimulationEngine.class);   // keeps the shared engine singleton untouched
        Mockito.when(engine.getEventQueue()).thenReturn(new EventQueue());
        model.setEngine(engine);
        model.buildSchedule();
        new NeetInterventionManager(model, new NeetLauncher.Config(2022, true, true, 5.)).buildSchedule();

        List<Event> yearly = Internals.yearlySchedule(model).getActions();
        int labourMarket = indexOf(yearly, SimPathsModel.Processes.LabourMarketUpdate);
        assertEquals(Processes.SELECT, Internals.eventType(yearly.get(labourMarket - 1)));
        assertEquals(Processes.AFTER_LABOUR_MARKET, Internals.eventType(yearly.get(labourMarket + 1)));
        assertEquals(Processes.MCS_SHOCK, Internals.eventType(yearly.get(indexOf(yearly, Person.Processes.HealthMCS2) + 1)));
        assertEquals(Processes.RECORD_HISTORY, Internals.eventType(yearly.get(indexOf(yearly, SimPathsModel.Processes.EndYear) - 1)));
        List<Event> first = Internals.firstYearSchedule(model).getActions();
        assertEquals(Processes.RECORD_HISTORY, Internals.eventType(first.get(indexOf(first, SimPathsModel.Processes.EndYear) - 1)));
    }

    @Test
    void gateSharesCoefficientsAndUninstallRestoresOriginals() {
        int n = Internals.LABOUR_SUPPLY_UTILITY_FIELDS.length;
        LinearRegression[] saved = new LinearRegression[n];
        LinearRegression[] originals = new LinearRegression[n];
        try {
            for (int i = 0; i < n; i++) {
                saved[i] = Internals.labourSupplyUtility(i);
                MultiKeyCoefficientMap map = new MultiKeyCoefficientMap(new String[]{"REGRESSOR"}, new String[]{"COEFFICIENT"});
                map.putValue("IncomeDiv100", 0.5 + i);
                originals[i] = new LinearRegression(map);
                Internals.setLabourSupplyUtility(i, originals[i]);
            }
            FullTimeGate.install(Set.of(1L));
            FullTimeGate.install(Set.of(2L));   // re-installing wraps the original, never a gate
            for (int i = 0; i < n; i++) {
                assertInstanceOf(FullTimeGate.class, Internals.labourSupplyUtility(i));
                assertEquals(0.5 + i, Internals.labourSupplyUtility(i).getCoefficient("IncomeDiv100"));
            }
            FullTimeGate.uninstall();
            for (int i = 0; i < n; i++) assertSame(originals[i], Internals.labourSupplyUtility(i));
        } finally {
            for (int i = 0; i < n; i++) Internals.setLabourSupplyUtility(i, saved[i]);
        }
    }

    private static int indexOf(List<Event> events, Enum<?> type) {
        for (int i = 0; i < events.size(); i++) {
            if (Internals.eventType(events.get(i)) == type) return i;
        }
        throw new AssertionError(type + " not found in schedule");
    }
}
