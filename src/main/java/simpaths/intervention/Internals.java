package simpaths.intervention;

import microsim.data.MultiKeyCoefficientMap;
import microsim.event.CollectionTargetEvent;
import microsim.event.Event;
import microsim.event.EventGroup;
import microsim.event.SingleTargetEvent;
import microsim.statistics.regression.LinearRegression;
import simpaths.data.Parameters;
import simpaths.model.SimPathsModel;

import java.lang.reflect.Field;
import java.util.Arrays;

/**
 * Every non-public SimPaths or JAS-mine member the NEET intervention touches, in one place.
 * All fields are resolved when this class first loads (in NeetInterventionManager.buildSchedule), so a renamed
 * internal stops the run before the simulation starts, with a message naming the missing member.
 */
final class Internals {

    static final String[] LABOUR_SUPPLY_UTILITY_FIELDS = {
            "regLabourSupplyUtilityMales", "regLabourSupplyUtilityFemales", "regLabourSupplyUtilitySingleDep",
            "regLabourSupplyUtilityACMales", "regLabourSupplyUtilityACFemales", "regLabourSupplyUtilityCouples"};

    private static final Field YEARLY_SCHEDULE = field(SimPathsModel.class, "yearlySchedule");
    private static final Field FIRST_YEAR_SCHEDULE = field(SimPathsModel.class, "firstYearSched");
    private static final Field SINGLE_EVENT_TYPE = field(SingleTargetEvent.class, "eventType");
    private static final Field COLLECTION_EVENT_TYPE = field(CollectionTargetEvent.class, "eventType");
    private static final Field REGRESSION_MAP = field(LinearRegression.class, "map");
    private static final Field[] LABOUR_SUPPLY_UTILITY = Arrays.stream(LABOUR_SUPPLY_UTILITY_FIELDS)
            .map(name -> field(Parameters.class, name)).toArray(Field[]::new);

    private Internals() {}

    static EventGroup yearlySchedule(SimPathsModel model) {
        return (EventGroup) get(YEARLY_SCHEDULE, model);
    }

    static EventGroup firstYearSchedule(SimPathsModel model) {
        return (EventGroup) get(FIRST_YEAR_SCHEDULE, model);
    }

    /** Process enum of a single-target or collection event; null for any other kind of event. */
    static Enum<?> eventType(Event event) {
        if (event instanceof SingleTargetEvent) return (Enum<?>) get(SINGLE_EVENT_TYPE, event);
        if (event instanceof CollectionTargetEvent) return (Enum<?>) get(COLLECTION_EVENT_TYPE, event);
        return null;
    }

    static MultiKeyCoefficientMap coefficientMap(LinearRegression regression) {
        return (MultiKeyCoefficientMap) get(REGRESSION_MAP, regression);
    }

    /** The i-th labour-supply utility regression held in Parameters (index into LABOUR_SUPPLY_UTILITY_FIELDS). */
    static LinearRegression labourSupplyUtility(int i) {
        return (LinearRegression) get(LABOUR_SUPPLY_UTILITY[i], null);
    }

    static void setLabourSupplyUtility(int i, LinearRegression regression) {
        try {
            LABOUR_SUPPLY_UTILITY[i].set(null, regression);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("NEET intervention needs " + owner.getName() + "." + name
                    + ", which no longer exists: update simpaths.intervention.Internals", e);
        }
    }

    private static Object get(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
