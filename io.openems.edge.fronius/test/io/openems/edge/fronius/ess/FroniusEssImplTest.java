package io.openems.edge.fronius.ess;

import static io.openems.edge.bridge.modbus.api.ElementToChannelConverter.DIRECT_1_TO_1;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import io.openems.common.types.OpenemsType;
import io.openems.edge.bridge.modbus.api.ElementToChannelConverter;
import io.openems.edge.bridge.modbus.sunspec.SunSpecPoint;
import io.openems.edge.bridge.modbus.sunspec.AbstractOpenemsSunSpecComponent;
import io.openems.edge.bridge.modbus.sunspec.DefaultSunSpecModel;
import io.openems.edge.bridge.modbus.sunspec.Point.BitFieldPoint;
import io.openems.edge.bridge.modbus.test.DummyModbusBridge;
import io.openems.edge.common.channel.BooleanDoc;
import io.openems.edge.common.channel.BooleanWriteChannel;
import io.openems.edge.common.channel.Channel;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.channel.EnumWriteChannel;
import io.openems.edge.common.channel.FloatDoc;
import io.openems.edge.common.channel.FloatWriteChannel;
import io.openems.edge.common.channel.IntegerDoc;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.GridMode;
import io.openems.edge.common.test.AbstractDummyOpenemsComponent;
import io.openems.edge.common.type.Phase.SingleOrAllPhase;
import io.openems.edge.common.test.AbstractComponentTest.TestCase;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.ess.dccharger.api.EssDcCharger;
import io.openems.edge.ess.power.api.Coefficient;
import io.openems.edge.ess.power.api.Constraint;
import io.openems.edge.ess.power.api.Pwr;
import io.openems.edge.ess.power.api.Relationship;
import io.openems.edge.ess.test.DummyPower;
import io.openems.edge.timedata.api.utils.CalculateEnergyFromPower;

public class FroniusEssImplTest {

	private enum TestChannelId implements io.openems.edge.common.channel.ChannelId {
		BOOL(Doc.of(OpenemsType.BOOLEAN)), //
		FLOAT(Doc.of(OpenemsType.FLOAT)), //
		INT(Doc.of(OpenemsType.INTEGER)), //
		ENUM(Doc.of(FroniusEssControlMode.values()));

		private final Doc doc;

		private TestChannelId(Doc doc) {
			this.doc = doc;
		}

		@Override
		public Doc doc() {
			return this.doc;
		}
	}

	private static class TestPower extends DummyPower {

		@Override
		public Constraint createSimpleConstraint(String description, io.openems.edge.ess.api.ManagedSymmetricEss ess,
				SingleOrAllPhase phase, Pwr pwr, Relationship relationship, int value) {
			return new Constraint.Simple(description, this.getCoefficient(ess, phase, pwr), relationship, value);
		}

		@Override
		public Coefficient getCoefficient(io.openems.edge.ess.api.ManagedSymmetricEss ess, SingleOrAllPhase phase,
				Pwr pwr) {
			return new Coefficient(0, ess.id(), phase, pwr);
		}
	}

	private static class ApplyPowerTestFroniusEssImpl extends FroniusEssImpl {

		private final Map<SunSpecPoint, Channel<?>> fakeSunSpecChannels = new HashMap<>();

		private BooleanWriteChannel chargeModeChannel;
		private BooleanWriteChannel dischargeModeChannel;
		private EnumWriteChannel chargeFromGridChannel;
		private IntegerWriteChannel revertTimeoutChannel;
		private FloatWriteChannel inRateChannel;
		private FloatWriteChannel outRateChannel;

		private ApplyPowerTestFroniusEssImpl() throws Exception {
			super();
		}

		private void setSunSpecInitializationCompleted(boolean value) throws Exception {
			Field field = AbstractOpenemsSunSpecComponent.class.getDeclaredField("isSunSpecInitializationCompleted");
			field.setAccessible(true);
			((AtomicBoolean) field.get(this)).set(value);
		}

		private void addFakeSunSpecChannel(SunSpecPoint point, Channel<?> channel) {
			this.fakeSunSpecChannels.put(point, channel);
		}

		@Override
		@SuppressWarnings("unchecked")
		protected <T extends Channel<?>> T getSunSpecChannelOrError(SunSpecPoint point) {
			return (T) this.fakeSunSpecChannels.get(point);
		}

		@Override
		@SuppressWarnings("unchecked")
		protected <T extends Channel<?>> Optional<T> getSunSpecChannel(SunSpecPoint point) {
			return Optional.ofNullable((T) this.fakeSunSpecChannels.get(point));
		}

		void callMapFirstPointToChannel(io.openems.edge.common.channel.ChannelId target,
				ElementToChannelConverter converter, SunSpecPoint... points) {
			this.mapFirstPointToChannel(target, converter, points);
		}
	}

	private static class DummyEssDcCharger extends AbstractDummyOpenemsComponent<DummyEssDcCharger>
			implements EssDcCharger {

		private DummyEssDcCharger(String id) {
			super(id, OpenemsComponent.ChannelId.values(), EssDcCharger.ChannelId.values());
		}

		@Override
		protected DummyEssDcCharger self() {
			return this;
		}
	}

	private static BooleanWriteChannel newBooleanWriteChannel(FroniusEssImpl sut) throws Exception {
		var constructor = BooleanWriteChannel.class.getDeclaredConstructor(
				io.openems.edge.common.component.OpenemsComponent.class,
				io.openems.edge.common.channel.ChannelId.class, BooleanDoc.class);
		constructor.setAccessible(true);
		return constructor.newInstance(sut, TestChannelId.BOOL, new BooleanDoc());
	}

	private static FloatWriteChannel newFloatWriteChannel(FroniusEssImpl sut) throws Exception {
		var constructor = FloatWriteChannel.class.getDeclaredConstructor(
				io.openems.edge.common.component.OpenemsComponent.class,
				io.openems.edge.common.channel.ChannelId.class, FloatDoc.class);
		constructor.setAccessible(true);
		return constructor.newInstance(sut, TestChannelId.FLOAT, new FloatDoc());
	}

	private static IntegerWriteChannel newIntegerWriteChannel(FroniusEssImpl sut) throws Exception {
		var constructor = IntegerWriteChannel.class.getDeclaredConstructor(
				io.openems.edge.common.component.OpenemsComponent.class,
				io.openems.edge.common.channel.ChannelId.class, IntegerDoc.class);
		constructor.setAccessible(true);
		return constructor.newInstance(sut, TestChannelId.INT, new IntegerDoc());
	}

	private static EnumWriteChannel newEnumWriteChannel(FroniusEssImpl sut) throws Exception {
		var constructor = EnumWriteChannel.class.getDeclaredConstructor(
				io.openems.edge.common.component.OpenemsComponent.class,
				io.openems.edge.common.channel.ChannelId.class,
				io.openems.edge.common.channel.EnumDoc.class,
				io.openems.common.types.OptionsEnum.class);
		constructor.setAccessible(true);
		return constructor.newInstance(sut, TestChannelId.ENUM, Doc.of(FroniusEssControlMode.values()),
				FroniusEssControlMode.UNDEFINED);
	}

	private static ComponentTest activate(FroniusEssImpl sut, boolean readOnly) throws Exception {
		return activate(sut, readOnly, false, 0, 10, new TestPower());
	}

	private static ComponentTest activate(FroniusEssImpl sut, boolean readOnly, boolean chargeFromGrid,
			int powerRateRevertTimeoutSeconds, int zeroCrossingHoldThresholdWatts, TestPower power) throws Exception {
		power.addEss(sut);
		return new ComponentTest(sut) //
				.addReference("setModbus", new DummyModbusBridge("modbus0")) //
				.addReference("power", power) //
				.activate(MyConfig.create() //
						.setId("ess0") //
						.setReadOnly(readOnly) //
						.setChargeFromGrid(chargeFromGrid) //
						.setModbusId("modbus0") //
						.setModbusUnitId(1) //
						.setPowerRateRevertTimeoutSeconds(powerRateRevertTimeoutSeconds) //
						.setZeroCrossingHoldThresholdWatts(zeroCrossingHoldThresholdWatts) //
						.build()) //
				.next(new TestCase());
	}

	private static void invokeNoArgs(FroniusEssImpl sut, String methodName) throws Exception {
		Method method = FroniusEssImpl.class.getDeclaredMethod(methodName);
		method.setAccessible(true);
		method.invoke(sut);
	}

	private static void setIntField(FroniusEssImpl sut, String fieldName, int value) throws Exception {
		Field field = FroniusEssImpl.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.setInt(sut, value);
	}

	private static Object getField(Object target, Class<?> owner, String fieldName) throws Exception {
		Field field = owner.getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(target);
	}

	private static FroniusEssControlMode invokeGetControlMode(FroniusEssImpl sut, int requestedActivePower)
			throws Exception {
		Method method = FroniusEssImpl.class.getDeclaredMethod("getControlMode", int.class);
		method.setAccessible(true);
		return (FroniusEssControlMode) method.invoke(sut, requestedActivePower);
	}

	@Test
	public void testReadOnlyModeIsUnmanaged() throws Exception {
		var sut = new FroniusEssImpl();
		var componentTest = activate(sut, true);

		assertFalse(sut.isManaged());
		assertEquals(GridMode.UNDEFINED, sut.getGridModeChannel().getNextValue().asEnum());

		componentTest.deactivate();
	}

	@Test
	public void testManagedModeIsManaged() throws Exception {
		var sut = new FroniusEssImpl();
		var componentTest = activate(sut, false);

		assertTrue(sut.isManaged());

		componentTest.deactivate();
	}

	@Test
	public void testAllowedPowerTracksSocExtremes() throws Exception {
		var sut = new FroniusEssImpl();
		sut._setMaxApparentPower(5000);
		sut.getMaxApparentPowerChannel().nextProcessImage();
		sut._setSoc(50);
		sut.getSocChannel().nextProcessImage();

		invokeNoArgs(sut, "updateAllowedPower");
		assertEquals(-5000, sut.getAllowedChargePowerChannel().getNextValue().get());
		assertEquals(5000, sut.getAllowedDischargePowerChannel().getNextValue().get());

		sut._setSoc(100);
		sut.getSocChannel().nextProcessImage();
		invokeNoArgs(sut, "updateAllowedPower");
		assertEquals(0, sut.getAllowedChargePowerChannel().getNextValue().get());
		assertEquals(5000, sut.getAllowedDischargePowerChannel().getNextValue().get());

		sut._setSoc(0);
		sut.getSocChannel().nextProcessImage();
		invokeNoArgs(sut, "updateAllowedPower");
		assertEquals(-5000, sut.getAllowedChargePowerChannel().getNextValue().get());
		assertEquals(0, sut.getAllowedDischargePowerChannel().getNextValue().get());
	}

	@Test
	public void testZeroCrossingControlModeOnDirectionChange() throws Exception {
		var sut = new FroniusEssImpl();
		sut._setDcDischargePower(400);
		sut.getDcDischargePowerChannel().nextProcessImage();

		assertEquals(FroniusEssControlMode.ZERO_CROSSING_HOLD, invokeGetControlMode(sut, -2500));
		assertEquals(FroniusEssControlMode.FOLLOW_SETPOINT, invokeGetControlMode(sut, 2500));

		sut._setDcDischargePower(0);
		sut.getDcDischargePowerChannel().nextProcessImage();
		assertEquals(FroniusEssControlMode.FOLLOW_SETPOINT, invokeGetControlMode(sut, -2500));
	}

	@Test
	public void testStaticConstraintHoldsAtZeroOnDirectionChange() throws Exception {
		var sut = new FroniusEssImpl();
		final var componentTest = activate(sut, false);

		sut._setDcDischargePower(400);
		sut.getDcDischargePowerChannel().nextProcessImage();
		sut.channel(FroniusEss.ChannelId.REQUESTED_ACTIVE_POWER).setNextValue(-2500);

		var constraints = sut.getStaticConstraints();
		assertEquals(1, constraints.length);
		assertNotNull(constraints[0]);
		assertEquals(0.0, constraints[0].value);
		assertEquals(FroniusEssControlMode.ZERO_CROSSING_HOLD,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());

		componentTest.deactivate();
	}

	@Test
	public void testApplyPowerWritesChargeDischargeZeroAndHold() throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();
		var chargeModeChannel = newBooleanWriteChannel(sut);
		var dischargeModeChannel = newBooleanWriteChannel(sut);
		var chargeFromGridChannel = newEnumWriteChannel(sut);
		var revertTimeoutChannel = newIntegerWriteChannel(sut);
		var inRateChannel = newFloatWriteChannel(sut);
		var outRateChannel = newFloatWriteChannel(sut);

		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124_StorCtl_Mod.CHARGE, chargeModeChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124_StorCtl_Mod.DISCHARGE, dischargeModeChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.CHA_GRI_SET, chargeFromGridChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.IN_OUT_W_RTE_RVRT_TMS, revertTimeoutChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.IN_W_RTE, inRateChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.OUT_W_RTE, outRateChannel);
		sut.setSunSpecInitializationCompleted(true);
		sut.channel(FroniusEss.ChannelId.REQUESTED_ACTIVE_POWER).setNextValue(0);
		sut.channel(ManagedSymmetricEss.ChannelId.ALLOWED_CHARGE_POWER).setNextValue(-5000);
		sut.channel(ManagedSymmetricEss.ChannelId.ALLOWED_DISCHARGE_POWER).setNextValue(5000);
		sut._setMaxApparentPower(5000);
		sut.getMaxApparentPowerChannel().nextProcessImage();

		sut.applyPower(-2500, 0);
		assertEquals(Boolean.TRUE, chargeModeChannel.getNextWriteValue().orElse(null));
		assertEquals(Boolean.TRUE, dischargeModeChannel.getNextWriteValue().orElse(null));
		assertEquals(DefaultSunSpecModel.S124_ChaGriSet.PV.getValue(), chargeFromGridChannel.getNextWriteValue().orElse(null));
		assertEquals(0, revertTimeoutChannel.getNextWriteValue().orElse(null));
		assertEquals(50.0f, inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(0.0f, outRateChannel.getNextWriteValue().orElse(null));
		assertEquals(FroniusEssControlMode.FOLLOW_SETPOINT,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());

		sut.applyPower(2500, 0);
		assertEquals(0.0f, inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(50.0f, outRateChannel.getNextWriteValue().orElse(null));

		sut.applyPower(0, 0);
		assertEquals(0.0f, inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(0.0f, outRateChannel.getNextWriteValue().orElse(null));

		sut._setDcDischargePower(400);
		sut.getDcDischargePowerChannel().nextProcessImage();
		sut.applyPower(-2500, 0);
		assertEquals(0.0f, inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(0.0f, outRateChannel.getNextWriteValue().orElse(null));
		assertEquals(FroniusEssControlMode.ZERO_CROSSING_HOLD,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());
	}

	@Test
	public void testZeroCrossingHoldTimesOutAndPersists() throws Exception {
		var sut = prepareApplyPowerSut(/* threshold */ 10, /* maxCycles */ 3);
		sut._setDcDischargePower(400);
		sut.getDcDischargePowerChannel().nextProcessImage();

		// First three sign-flip cycles stay in the hold branch and write 0,0.
		for (int i = 1; i <= 3; i++) {
			sut.applyPower(-2500, 0);
			assertEquals(0.0f, sut.inRateChannel.getNextWriteValue().orElse(null));
			assertEquals(0.0f, sut.outRateChannel.getNextWriteValue().orElse(null));
			assertEquals(FroniusEssControlMode.ZERO_CROSSING_HOLD,
					sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());
		}
		assertNotEquals(Boolean.TRUE,
				sut.channel(FroniusEss.ChannelId.ZERO_CROSSING_HOLD_TIMED_OUT).getNextValue().get());

		// Fourth cycle exceeds the budget: warning fires, requested direction is applied.
		sut.applyPower(-2500, 0);
		assertEquals(Boolean.TRUE,
				sut.channel(FroniusEss.ChannelId.ZERO_CROSSING_HOLD_TIMED_OUT).getNextValue().get());
		assertEquals(50.0f, sut.inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(0.0f, sut.outRateChannel.getNextWriteValue().orElse(null));
		assertEquals(FroniusEssControlMode.FOLLOW_SETPOINT,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());

		// Fifth cycle: sign flip still present, but latch keeps hold disabled.
		sut.applyPower(-2500, 0);
		assertEquals(50.0f, sut.inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(FroniusEssControlMode.FOLLOW_SETPOINT,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());
		assertEquals(Boolean.TRUE,
				sut.channel(FroniusEss.ChannelId.ZERO_CROSSING_HOLD_TIMED_OUT).getNextValue().get());
	}

	@Test
	public void testZeroCrossingHoldClearsAfterNaturalCompletion() throws Exception {
		var sut = prepareApplyPowerSut(10, 10);
		sut._setDcDischargePower(400);
		sut.getDcDischargePowerChannel().nextProcessImage();

		sut.applyPower(-2500, 0);
		sut.applyPower(-2500, 0);
		assertEquals(FroniusEssControlMode.ZERO_CROSSING_HOLD,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());

		// Device settled below the threshold — hold should clear naturally.
		sut._setDcDischargePower(5);
		sut.getDcDischargePowerChannel().nextProcessImage();
		sut.applyPower(-2500, 0);

		assertEquals(FroniusEssControlMode.FOLLOW_SETPOINT,
				sut.channel(FroniusEss.ChannelId.CONTROL_MODE).getNextValue().asEnum());
		assertEquals(50.0f, sut.inRateChannel.getNextWriteValue().orElse(null));
		assertEquals(Boolean.FALSE,
				sut.channel(FroniusEss.ChannelId.ZERO_CROSSING_HOLD_TIMED_OUT).getNextValue().get());
	}

	private static ApplyPowerTestFroniusEssImpl prepareApplyPowerSut(int threshold, int maxCycles) throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();
		sut.chargeModeChannel = newBooleanWriteChannel(sut);
		sut.dischargeModeChannel = newBooleanWriteChannel(sut);
		sut.chargeFromGridChannel = newEnumWriteChannel(sut);
		sut.revertTimeoutChannel = newIntegerWriteChannel(sut);
		sut.inRateChannel = newFloatWriteChannel(sut);
		sut.outRateChannel = newFloatWriteChannel(sut);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124_StorCtl_Mod.CHARGE, sut.chargeModeChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124_StorCtl_Mod.DISCHARGE, sut.dischargeModeChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.CHA_GRI_SET, sut.chargeFromGridChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.IN_OUT_W_RTE_RVRT_TMS, sut.revertTimeoutChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.IN_W_RTE, sut.inRateChannel);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.OUT_W_RTE, sut.outRateChannel);
		sut.setSunSpecInitializationCompleted(true);
		setIntField(sut, "zeroCrossingHoldThresholdWatts", threshold);
		setIntField(sut, "zeroCrossingHoldMaxCycles", maxCycles);
		sut._setMaxApparentPower(5000);
		sut.getMaxApparentPowerChannel().nextProcessImage();
		return sut;
	}

	@Test
	public void testGridModeFollowsEcpConn() throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();
		var ecpConnChannel = newBooleanWriteChannel(sut);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S122_ECPConn.CONNECTED, ecpConnChannel);

		invokeNoArgs(sut, "installUpdateGridMode");

		// Seeded with the channel's empty nextValue (null), so GridMode resolves to UNDEFINED.
		assertEquals(GridMode.UNDEFINED, sut.getGridModeChannel().getNextValue().asEnum());

		ecpConnChannel.setNextValue(true);
		assertEquals(GridMode.ON_GRID, sut.getGridModeChannel().getNextValue().asEnum());

		ecpConnChannel.setNextValue(false);
		assertEquals(GridMode.OFF_GRID, sut.getGridModeChannel().getNextValue().asEnum());
	}

	@Test
	public void testBatteryDisconnectedWarningFollowsStorConn() throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();
		var storConnChannel = newBooleanWriteChannel(sut);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S122_StorConn.CONNECTED, storConnChannel);

		invokeNoArgs(sut, "installUpdateBatteryConnected");

		var warning = sut.channel(FroniusEss.ChannelId.BATTERY_DISCONNECTED);

		// Seeded with empty nextValue — warning stays null until the device responds.
		assertNull(warning.getNextValue().get());

		storConnChannel.setNextValue(true);
		assertEquals(Boolean.FALSE, warning.getNextValue().get());

		storConnChannel.setNextValue(false);
		assertEquals(Boolean.TRUE, warning.getNextValue().get());
	}

	@Test
	public void testFroniusUsesOneAggregatedCharger() throws Exception {
		var sut = new FroniusEssImpl();
		var charger0 = new DummyEssDcCharger("charger0");

		sut.addCharger(charger0);
		sut.<Channel<Integer>>channel(FroniusEss.ChannelId.PV1_POWER).setNextValue(1200);
		sut.<Channel<Integer>>channel(FroniusEss.ChannelId.PV2_POWER).setNextValue(800);
		invokeNoArgs(sut, "updatePvProduction");

		assertEquals(2000, charger0.getActualPowerChannel().getNextValue().get());
		var charger1 = new DummyEssDcCharger("charger1");
		assertThrows(IllegalStateException.class, () -> sut.addCharger(charger1));

		sut.removeCharger(charger0);
		assertNull(charger0.getActualPowerChannel().getNextValue().get());
	}

	@Test
	public void testSocChannelMappingFromS124ChaState() throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();
		var chaStateChannel = newIntegerWriteChannel(sut);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.CHA_STATE, chaStateChannel);

		sut.callMapFirstPointToChannel(SymmetricEss.ChannelId.SOC, DIRECT_1_TO_1, DefaultSunSpecModel.S124.CHA_STATE);

		chaStateChannel.setNextValue(75);
		assertEquals(75, sut.getSocChannel().getNextValue().get());

		chaStateChannel.setNextValue(0);
		assertEquals(0, sut.getSocChannel().getNextValue().get());
	}

	@Test
	public void testSmokeActivation() throws Exception {
		activate(new FroniusEssImpl(), true).deactivate();
	}

	@Test
	public void testS160ModuleDcEvtChannelIdsAreNamespacedPerModule() throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();

		var module3 = (BitFieldPoint) DefaultSunSpecModel.S160.MODULE_3_DCEVT.get();
		var module4 = (BitFieldPoint) DefaultSunSpecModel.S160.MODULE_4_DCEVT.get();

		var bits3 = sut.getBitPoints(module3);
		var bits4 = sut.getBitPoints(module4);
		assertNotNull(bits3);
		assertNotNull(bits4);
		assertEquals(DefaultSunSpecModel.S160_Module_DCEvt.values().length, bits3.length);

		// Bit 0 is GROUND_FAULT; each module must resolve to its own collision-free
		// Channel-ID instead of the shared "S160ModuleDcEvtGroundFault".
		assertEquals("S160Module3DcEvtGroundFault", bits3[0].getChannelId().id());
		assertEquals("S160Module4DcEvtGroundFault", bits4[0].getChannelId().id());
		assertNotEquals(bits3[0].getChannelId().id(), bits4[0].getChannelId().id());

		// Non-module bit-fields (e.g. the global S160 event flags) keep the defaults.
		var globalEvt = (BitFieldPoint) DefaultSunSpecModel.S160.EVT.get();
		assertNull(sut.getBitPoints(globalEvt));
	}

	@Test
	public void testComponentDirectlyImplementsOpenemsServiceInterfaces() {
		// DS registers a @Component without an explicit "service" attribute only under
		// the interfaces named directly in the implementation class' "implements"
		// clause - inherited/transitively-extended interfaces are not included. The
		// component must therefore directly list OpenemsComponent (so the
		// ComponentManager tracks it, otherwise it is endlessly "restarted") and
		// ManagedSymmetricEss/SymmetricEss (so Ess.Power drives applyPower and _sum sees
		// the telemetry). Guards against regressing to "implements FroniusEss" only.
		var directInterfaces = java.util.Arrays.asList(FroniusEssImpl.class.getInterfaces());
		assertTrue(directInterfaces.contains(io.openems.edge.common.component.OpenemsComponent.class));
		assertTrue(directInterfaces.contains(io.openems.edge.ess.api.HybridEss.class));
		assertTrue(directInterfaces.contains(ManagedSymmetricEss.class));
		assertTrue(directInterfaces.contains(SymmetricEss.class));
		assertTrue(directInterfaces.contains(io.openems.edge.bridge.modbus.api.ModbusComponent.class));
	}

	@Test
	public void testActivePowerMappedFromAcInverterModel() throws Exception {
		// On a hybrid inverter SymmetricEss.ACTIVE_POWER must reflect the inverter's
		// total AC active power (model 113 W), not the battery DC power.
		var sut = new ApplyPowerTestFroniusEssImpl();
		var acWattChannel = newIntegerWriteChannel(sut);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S113.W, acWattChannel);

		sut.callMapFirstPointToChannel(SymmetricEss.ChannelId.ACTIVE_POWER, DIRECT_1_TO_1, DefaultSunSpecModel.S113.W);

		acWattChannel.setNextValue(3300);
		assertEquals(3300, sut.getActivePowerChannel().getNextValue().get());
	}

	@Test
	public void testDcDischargePowerIsBatteryOnly() throws Exception {
		// HybridEss.DC_DISCHARGE_POWER = discharge (S160 module 4) - charge (module 3),
		// i.e. the battery-only DC power, independent of PV and AC.
		var sut = new ApplyPowerTestFroniusEssImpl();
		invokeNoArgs(sut, "installUpdateDcDischargePower");

		sut.channel(FroniusEss.ChannelId.DISCHARGE_POWER).setNextValue(1800);
		sut.channel(FroniusEss.ChannelId.CHARGE_POWER).setNextValue(0);
		assertEquals(1800, sut.getDcDischargePowerChannel().getNextValue().get());

		sut.channel(FroniusEss.ChannelId.DISCHARGE_POWER).setNextValue(0);
		sut.channel(FroniusEss.ChannelId.CHARGE_POWER).setNextValue(1200);
		assertEquals(-1200, sut.getDcDischargePowerChannel().getNextValue().get());
	}

	@Test
	public void testDcEnergyRoutesIntoChargeAndDischargeChannels() throws Exception {
		var sut = new ApplyPowerTestFroniusEssImpl();
		var chargeEnergy = (CalculateEnergyFromPower) getField(sut, FroniusEssImpl.class, "calculateDcChargeEnergy");
		var dischargeEnergy = (CalculateEnergyFromPower) getField(sut, FroniusEssImpl.class,
				"calculateDcDischargeEnergy");
		chargeEnergy.setBaseEnergyManually(0);
		dischargeEnergy.setBaseEnergyManually(0);

		sut._setDcDischargePower(900);
		sut.getDcDischargePowerChannel().nextProcessImage();
		invokeNoArgs(sut, "updateDcEnergy");

		assertEquals(Integer.valueOf(0), getField(chargeEnergy, CalculateEnergyFromPower.class, "lastPower"));
		assertEquals(Integer.valueOf(900), getField(dischargeEnergy, CalculateEnergyFromPower.class, "lastPower"));

		sut._setDcDischargePower(-700);
		sut.getDcDischargePowerChannel().nextProcessImage();
		invokeNoArgs(sut, "updateDcEnergy");

		assertEquals(Integer.valueOf(700), getField(chargeEnergy, CalculateEnergyFromPower.class, "lastPower"));
		assertEquals(Integer.valueOf(0), getField(dischargeEnergy, CalculateEnergyFromPower.class, "lastPower"));
	}

	@Test
	public void testSurplusPowerIsNull() throws Exception {
		assertNull(new ApplyPowerTestFroniusEssImpl().getSurplusPower());
	}

	@Test
	public void testBatteryPowerLimitReadsFloatWChaMaxChannel() throws Exception {
		// S124.WChaMax is a scaled READ_WRITE point, i.e. a FloatWriteChannel on the
		// Gen24 Float storage variant. getBatteryPowerLimit() must read it without a
		// ClassCastException and convert the Float to the Integer the power model uses.
		var sut = new ApplyPowerTestFroniusEssImpl();
		var wChaMax = newFloatWriteChannel(sut);
		sut.addFakeSunSpecChannel(DefaultSunSpecModel.S124.W_CHA_MAX, wChaMax);
		wChaMax.setNextValue(6980f);

		Method method = FroniusEssImpl.class.getDeclaredMethod("getBatteryPowerLimit");
		method.setAccessible(true);
		assertEquals(Integer.valueOf(6980), method.invoke(sut));
	}
}