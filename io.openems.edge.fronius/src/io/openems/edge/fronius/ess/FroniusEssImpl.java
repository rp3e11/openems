package io.openems.edge.fronius.ess;

import static io.openems.edge.bridge.modbus.api.ElementToChannelConverter.DIRECT_1_TO_1;
import static io.openems.edge.common.event.EdgeEventConstants.TOPIC_CYCLE_AFTER_PROCESS_IMAGE;
import static io.openems.edge.common.type.Phase.SingleOrAllPhase.ALL;
import static io.openems.edge.ess.power.api.Pwr.ACTIVE;
import static io.openems.edge.ess.power.api.Relationship.EQUALS;
import static org.osgi.service.component.annotations.ConfigurationPolicy.REQUIRE;
import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicy.DYNAMIC;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.Map;
import java.util.function.Consumer;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;
import org.osgi.service.event.propertytypes.EventTopics;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.collect.ImmutableMap;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.exceptions.OpenemsException;
import io.openems.common.types.OpenemsType;
import io.openems.common.utils.IntUtils;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.bridge.modbus.sunspec.DefaultSunSpecModel;
import io.openems.edge.bridge.modbus.sunspec.Point.BitFieldPoint;
import io.openems.edge.bridge.modbus.sunspec.Point.BitFieldPoint.SunSpecBitPoint;
import io.openems.edge.bridge.modbus.sunspec.Point.BitPoint;
import io.openems.edge.bridge.modbus.sunspec.SunSpecModel;
import io.openems.edge.bridge.modbus.sunspec.ess.AbstractSunSpecEss;
import io.openems.edge.common.channel.BooleanWriteChannel;
import io.openems.edge.common.channel.Channel;
import io.openems.edge.common.channel.ChannelUtils;
import io.openems.edge.common.channel.EnumWriteChannel;
import io.openems.edge.common.channel.FloatWriteChannel;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.channel.value.Value;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.GridMode;
import io.openems.edge.common.taskmanager.Priority;
import io.openems.edge.common.type.TypeUtils;
import io.openems.edge.ess.api.HybridEss;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.ess.dccharger.api.EssDcCharger;
import io.openems.edge.ess.power.api.Constraint;
import io.openems.edge.ess.power.api.Power;
import io.openems.edge.timedata.api.Timedata;
import io.openems.edge.timedata.api.TimedataProvider;
import io.openems.edge.timedata.api.utils.CalculateEnergyFromPower;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Ess.Fronius.GEN24", //
		immediate = true, //
		configurationPolicy = REQUIRE)
@EventTopics({ TOPIC_CYCLE_AFTER_PROCESS_IMAGE })
@GenerateTargetsFromReferences("Modbus")
public class FroniusEssImpl extends AbstractSunSpecEss
		implements FroniusEss, HybridEss, ManagedSymmetricEss, SymmetricEss, ModbusComponent, OpenemsComponent,
		EventHandler, TimedataProvider {

	private final Logger log = LoggerFactory.getLogger(FroniusEssImpl.class);
	private final CalculateEnergyFromPower calculateDcChargeEnergy = new CalculateEnergyFromPower(this,
			HybridEss.ChannelId.DC_CHARGE_ENERGY);
	private final CalculateEnergyFromPower calculateDcDischargeEnergy = new CalculateEnergyFromPower(this,
			HybridEss.ChannelId.DC_DISCHARGE_ENERGY);

	private static final int READ_FROM_MODBUS_BLOCK = 1;

	private static final Map<SunSpecModel, Priority> ACTIVE_MODELS = ImmutableMap.<SunSpecModel, Priority>builder() //
			.put(DefaultSunSpecModel.S_1, Priority.LOW) //
			// S_111 (single-phase) / S_113 (three-phase) expose the inverter's total AC
			// active power, which for a hybrid inverter already includes the battery flow.
			// This is mapped to SymmetricEss.ACTIVE_POWER (see HybridEss handling below).
			.put(DefaultSunSpecModel.S_111, Priority.LOW) //
			.put(DefaultSunSpecModel.S_113, Priority.HIGH) //
			.put(DefaultSunSpecModel.S_121, Priority.LOW) //
			.put(DefaultSunSpecModel.S_122, Priority.LOW) //
			.put(DefaultSunSpecModel.S_124, Priority.HIGH) //
			.put(DefaultSunSpecModel.S_160, Priority.HIGH) //
			.build();

	/**
	 * Registered PV/MPPT charger; fed with the summed PV production from S160 modules
	 * 1 & 2.
	 *
	 * <p>
	 * The GEN24 exposes two PV MPPT inputs, but they belong to one hybrid inverter and
	 * are represented as one logical {@link EssDcCharger} in OpenEMS.
	 */
	private volatile EssDcCharger charger = null;
	/** Latest PV production [W] pushed to the chargers; cached so a late-registering
	 * charger immediately receives the current value. */
	private volatile Integer pvProductionPower = null;

	private boolean readOnly;
	private boolean chargeFromGrid;
	private int powerRateRevertTimeoutSeconds;
	private int zeroCrossingHoldThresholdWatts;
	private int zeroCrossingHoldMaxCycles;
	private int zeroCrossingHoldCycles;
	private boolean zeroCrossingHoldTimedOut;
	private boolean storageControlSettingsInitialized;

	@Reference
	private Power power;

	@Reference(policy = DYNAMIC, policyOption = GREEDY, cardinality = OPTIONAL)
	private volatile Timedata timedata = null;

	@Override
	@Reference(//
			policy = STATIC, policyOption = GREEDY, cardinality = MANDATORY, //
			target = "(&(id=${config.modbus_id})(enabled=true))")
	protected void setModbus(BridgeModbus modbus) {
		super.setModbus(modbus);
	}

	public FroniusEssImpl() throws OpenemsException {
		super(//
				ACTIVE_MODELS, //
				OpenemsComponent.ChannelId.values(), //
				io.openems.edge.bridge.modbus.api.ModbusComponent.ChannelId.values(), //
				ManagedSymmetricEss.ChannelId.values(), //
				SymmetricEss.ChannelId.values(), //
				HybridEss.ChannelId.values(), //
				FroniusEss.ChannelId.values() //
		);
	}

	@Activate
	private void activate(ComponentContext context, Config config) throws OpenemsException {
		this.readOnly = config.readOnly();
		this.chargeFromGrid = config.chargeFromGrid();
		this.powerRateRevertTimeoutSeconds = config.powerRateRevertTimeoutSeconds();
		this.zeroCrossingHoldThresholdWatts = config.zeroCrossingHoldThresholdWatts();
		this.zeroCrossingHoldMaxCycles = config.zeroCrossingHoldMaxCycles();
		this.zeroCrossingHoldCycles = 0;
		this.zeroCrossingHoldTimedOut = false;
		this.storageControlSettingsInitialized = false;
		super.activate(context, config.id(), config.alias(), config.enabled(), config.modbusUnitId(),
				READ_FROM_MODBUS_BLOCK);
		this.installUpdateDcDischargePower();
		this.setControlMode(FroniusEssControlMode.UNDEFINED);
		if (config.capacity() > 0) {
			this._setCapacity(config.capacity());
		}
	}

	@Deactivate
	protected void deactivate() {
		this.clearCharger();
		this.storageControlSettingsInitialized = false;
		this.zeroCrossingHoldCycles = 0;
		this.zeroCrossingHoldTimedOut = false;
		this.setControlMode(FroniusEssControlMode.UNDEFINED);
		super.deactivate();
	}

	@Override
	protected void onSunSpecInitializationCompleted() {
		super.onSunSpecInitializationCompleted();

		this.mapFirstPointToChannel(FroniusEss.ChannelId.SERIAL_NUMBER, DIRECT_1_TO_1, DefaultSunSpecModel.S1.SN);
		this.mapFirstPointToChannel(SymmetricEss.ChannelId.MAX_APPARENT_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S121.V_A_MAX, DefaultSunSpecModel.S121.W_MAX, DefaultSunSpecModel.S124.W_CHA_MAX);
		this.mapFirstPointToChannel(SymmetricEss.ChannelId.SOC, DIRECT_1_TO_1, DefaultSunSpecModel.S124.CHA_STATE);
		this.mapFirstPointToChannel(FroniusEss.ChannelId.MIN_RESERVE_PERCENT, DIRECT_1_TO_1,
				DefaultSunSpecModel.S124.MIN_RSV_PCT);
		// SymmetricEss.ACTIVE_POWER is the inverter's total AC active power (model
		// 113 three-phase / 111 single-phase). On a hybrid inverter this already
		// includes the battery contribution, so the energy monitor must NOT also count
		// the DC battery separately. The battery-only DC power is published on
		// HybridEss.DC_DISCHARGE_POWER and the PV-only DC power via the EssDcCharger,
		// which is how OpenEMS' Sum avoids double-counting (see readme).
		this.mapFirstPointToChannel(SymmetricEss.ChannelId.ACTIVE_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S113.W, DefaultSunSpecModel.S111.W);
		// Per Fronius "Gen24 Primo/Symo Inverter Register Map (Float, storage, ROW)":
		// S160 reports N=4 with module 3 IDStr "StCha" (battery charge) and module 4
		// IDStr "StDisCha" (battery discharge); modules 1 & 2 are the PV MPPT strings.
		// The battery side is exposed as one logical battery path by the inverter even
		// when approved battery systems scale via additional modules/towers behind it.
		// When validating other GEN24 variants, confirm via S160.MODULE_n_ID_STR before
		// trusting these indices.
		this.mapFirstPointToChannel(FroniusEss.ChannelId.CHARGE_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S160.MODULE_3_DCW);
		this.mapFirstPointToChannel(FroniusEss.ChannelId.DISCHARGE_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S160.MODULE_4_DCW);
		this.mapFirstPointToChannel(FroniusEss.ChannelId.PV1_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S160.MODULE_1_DCW);
		this.mapFirstPointToChannel(FroniusEss.ChannelId.PV2_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S160.MODULE_2_DCW);
		this.installUpdateAllowedPower();
		this.installUpdateGridMode();
		this.installUpdateBatteryConnected();
		this.installUpdatePvProduction();
	}

	/**
	 * The generated S160 model reuses one {@code S160_Module_DCEvt} bit-field enum
	 * for every MPPT module (MODULE_1_DCEVT … MODULE_4_DCEVT), so each bit resolves
	 * to the same Channel-ID (e.g. {@code S160ModuleDcEvtGroundFault}). On a GEN24
	 * that reports more than one module this makes SunSpec initialization fail with a
	 * "Duplicated Channel-ID" error and the component never starts. Re-namespace the
	 * bits per module ({@code S160Module3DcEvtGroundFault}, …) so every module gets
	 * its own diagnostic channels.
	 */
	@Override
	protected SunSpecBitPoint[] getBitPoints(BitFieldPoint bfp) {
		final var prefix = "S160_MODULE_";
		final var suffix = "_DCEVT";
		var name = bfp.name;
		if (!name.startsWith(prefix) || !name.endsWith(suffix)) {
			return null;
		}
		var moduleToken = name.substring(prefix.length(), name.length() - suffix.length());
		var defaults = DefaultSunSpecModel.S160_Module_DCEvt.values();
		var result = new SunSpecBitPoint[defaults.length];
		for (var i = 0; i < defaults.length; i++) {
			var original = defaults[i].get();
			var uniqueName = prefix + moduleToken + "_" + original.name.substring(prefix.length());
			result[i] = moduleBitPoint(uniqueName, original.bit);
		}
		return result;
	}

	private static SunSpecBitPoint moduleBitPoint(String name, int bit) {
		var point = new BitPoint(bit, name, "");
		return new SunSpecBitPoint() {
			@Override
			public String name() {
				return name;
			}

			@Override
			public BitPoint get() {
				return point;
			}
		};
	}

	@Override
	public Constraint[] getStaticConstraints() throws OpenemsNamedException {
		if (this.readOnly) {
			this.setControlMode(FroniusEssControlMode.UNDEFINED);
			return Power.NO_CONSTRAINTS;
		}

		var requestedActivePower = this.getRequestedActivePowerChannel().getNextValue().orElse(null);
		if (requestedActivePower == null) {
			requestedActivePower = this.getRequestedActivePowerChannel().value().orElse(0);
		}
		var controlMode = this.getControlMode(requestedActivePower);
		this.setControlMode(controlMode);
		if (controlMode == FroniusEssControlMode.ZERO_CROSSING_HOLD) {
			return new Constraint[] { //
					this.createPowerConstraint("GEN24 Zero Crossing Hold", ALL, ACTIVE, EQUALS, 0) //
			};
		}
		return Power.NO_CONSTRAINTS;
	}

	private void installUpdateDcDischargePower() {
		// HybridEss.DC_DISCHARGE_POWER is the battery-only DC power: positive for
		// discharge, negative for charge. S160 module 3 (charge) and module 4 (discharge)
		// are read in the same Modbus task, so reading getNextValue() on either trigger
		// yields the current cycle's pair. Recomputes twice per cycle but converges.
		Consumer<Value<Integer>> updateDcDischargePower = ignore -> this._setDcDischargePower(TypeUtils.subtract(
				this.getDischargePowerChannel().getNextValue().get(),
				this.getChargePowerChannel().getNextValue().get()));
		this.getChargePowerChannel().onSetNextValue(updateDcDischargePower);
		this.getDischargePowerChannel().onSetNextValue(updateDcDischargePower);
		updateDcDischargePower.accept(this.getChargePowerChannel().getNextValue());
	}

	private void installUpdatePvProduction() {
		// PV (DC) production is S160 module 1 + module 2 (the MPPT strings), mapped to
		// the PV1_POWER/PV2_POWER Integer channels. Their sum is pushed into the
		// registered EssDcCharger so OpenEMS' Sum reports it as DC production.
		Consumer<Value<Integer>> updatePvProduction = ignore -> this.updatePvProduction();
		this.getPv1PowerChannel().onSetNextValue(updatePvProduction);
		this.getPv2PowerChannel().onSetNextValue(updatePvProduction);
		this.updatePvProduction();
	}

	private void updatePvProduction() {
		var pvProduction = IntUtils.sumInteger(//
				this.getPv1PowerChannel().getNextValue().get(), //
				this.getPv2PowerChannel().getNextValue().get());
		this.pvProductionPower = pvProduction;
		var charger = this.charger;
		if (charger != null) {
			charger.getActualPowerChannel().setNextValue(pvProduction);
		}
	}

	@Override
	public void addCharger(EssDcCharger charger) {
		if (this.charger != null && this.charger != charger) {
			throw new IllegalStateException(
					"Fronius GEN24 supports exactly one EssDcCharger per ESS; aggregate both PV MPPTs in that charger.");
		}
		this.charger = charger;
		// Seed the charger with the most recent PV production so it has a value before
		// the next Modbus read cycle fires the listener.
		charger.getActualPowerChannel().setNextValue(this.pvProductionPower);
	}

	@Override
	public void removeCharger(EssDcCharger charger) {
		if (this.charger == charger) {
			this.clearCharger();
		}
	}

	private void clearCharger() {
		var charger = this.charger;
		if (charger != null) {
			charger.getActualPowerChannel().setNextValue(null);
			this.charger = null;
		}
	}

	@Override
	public void handleEvent(Event event) {
		if (!this.isEnabled()) {
			return;
		}
		switch (event.getTopic()) {
		case TOPIC_CYCLE_AFTER_PROCESS_IMAGE -> this.updateDcEnergy();
		}
	}

	private void updateDcEnergy() {
		var dcDischargePower = this.getDcDischargePower().get();
		if (dcDischargePower == null) {
			this.calculateDcChargeEnergy.update(null);
			this.calculateDcDischargeEnergy.update(null);
		} else if (dcDischargePower > 0) {
			this.calculateDcChargeEnergy.update(0);
			this.calculateDcDischargeEnergy.update(dcDischargePower);
		} else {
			this.calculateDcChargeEnergy.update(dcDischargePower * -1);
			this.calculateDcDischargeEnergy.update(0);
		}
	}

	@Override
	public Timedata getTimedata() {
		return this.timedata;
	}

	@Override
	public Integer getSurplusPower() {
		// No surplus-feed-to-grid handling for the GEN24 (the device runs its own
		// self-consumption optimisation); the Surplus-Feed-To-Grid controller is unused.
		return null;
	}

	private void installAllowedPowerListener(Channel<Integer> channel) {
		Consumer<Value<Integer>> updateAllowedPower = ignore -> this.updateAllowedPower();
		channel.onSetNextValue(updateAllowedPower);
		updateAllowedPower.accept(channel.getNextValue());
	}

	private void installUpdateAllowedPower() {
		this.installAllowedPowerListener(this.getSocChannel());
		this.<Channel<Integer>>getSunSpecChannel(DefaultSunSpecModel.S124.W_CHA_MAX)
				.ifPresent(this::installAllowedPowerListener);
	}

	private void updateAllowedPower() {
		Integer basePower = this.getBatteryPowerLimit();
		if (basePower == null || basePower <= 0) {
			this.getAllowedChargePowerChannel().setNextValue(null);
			this._setAllowedDischargePower((Integer) null);
			return;
		}

		Integer soc = this.getSocChannel().getNextValue().orElse(null);
		this.getAllowedChargePowerChannel().setNextValue(soc != null && soc >= 100 ? 0 : -basePower);
		this._setAllowedDischargePower(soc != null && soc <= 0 ? 0 : basePower);
	}

	private void installUpdateGridMode() {
		this.<Channel<Boolean>>getSunSpecChannel(DefaultSunSpecModel.S122_ECPConn.CONNECTED).ifPresent(connectedChannel -> {
			Consumer<Value<Boolean>> updateGridMode = value -> {
				Boolean connected = value.get();
				if (connected == null) {
					this.getGridModeChannel().setNextValue(GridMode.UNDEFINED);
					return;
				}
				this.getGridModeChannel().setNextValue(connected ? GridMode.ON_GRID : GridMode.OFF_GRID);
			};
			connectedChannel.onSetNextValue(updateGridMode);
			updateGridMode.accept(connectedChannel.getNextValue());
		});
	}

	private void installUpdateBatteryConnected() {
		this.<Channel<Boolean>>getSunSpecChannel(DefaultSunSpecModel.S122_StorConn.CONNECTED).ifPresent(connectedChannel -> {
			Consumer<Value<Boolean>> updateBatteryConnected = value -> {
				Boolean connected = value.get();
				if (connected == null) {
					this.channel(FroniusEss.ChannelId.BATTERY_DISCONNECTED).setNextValue(null);
					return;
				}
				this.channel(FroniusEss.ChannelId.BATTERY_DISCONNECTED).setNextValue(!connected);
			};
			connectedChannel.onSetNextValue(updateBatteryConnected);
			updateBatteryConnected.accept(connectedChannel.getNextValue());
		});
	}

	@Override
	public void applyPower(int activePower, int reactivePower) throws OpenemsNamedException {
		this.channel(FroniusEss.ChannelId.REQUESTED_ACTIVE_POWER).setNextValue(activePower);
		if (this.readOnly || !this.isSunSpecInitializationCompleted()) {
			return;
		}

		this.ensureStorageControlSettingsInitialized();

		var controlMode = this.getControlMode(activePower);
		if (controlMode == FroniusEssControlMode.ZERO_CROSSING_HOLD) {
			this.zeroCrossingHoldCycles++;
			if (this.zeroCrossingHoldMaxCycles > 0
					&& this.zeroCrossingHoldCycles > this.zeroCrossingHoldMaxCycles) {
				this.zeroCrossingHoldTimedOut = true;
				this.zeroCrossingHoldCycles = 0;
				this.channel(FroniusEss.ChannelId.ZERO_CROSSING_HOLD_TIMED_OUT).setNextValue(true);
				controlMode = FroniusEssControlMode.FOLLOW_SETPOINT;
			} else {
				this.setControlMode(controlMode);
				this.setPowerRate(0.0f, 0.0f);
				return;
			}
		}
		this.setControlMode(controlMode);

		int maxPower = this.getDirectionalPowerLimit(activePower);
		float rawPercentage = Math.abs(activePower) * 100.0f / maxPower;
		if (rawPercentage > 100.0f) {
			this.logDebug(this.log, "Requested " + activePower + " W exceeds directional limit " + maxPower
					+ " W; clamping setpoint to 100%");
		}
		float requestedPercentage = Math.min(100.0f, rawPercentage);

		if (activePower < 0) {
			this.setPowerRate(requestedPercentage, 0.0f);
		} else if (activePower > 0) {
			this.setPowerRate(0.0f, requestedPercentage);
		} else {
			this.setPowerRate(0.0f, 0.0f);
		}
	}

	private void ensureStorageControlSettingsInitialized() throws OpenemsNamedException {
		if (this.storageControlSettingsInitialized) {
			return;
		}
		this.<BooleanWriteChannel>getSunSpecChannelOrError(DefaultSunSpecModel.S124_StorCtl_Mod.CHARGE)
				.setNextWriteValue(true);
		this.<BooleanWriteChannel>getSunSpecChannelOrError(DefaultSunSpecModel.S124_StorCtl_Mod.DISCHARGE)
				.setNextWriteValue(true);
		ChannelUtils.setWriteValueIfNotRead(
				this.<EnumWriteChannel>getSunSpecChannelOrError(DefaultSunSpecModel.S124.CHA_GRI_SET),
				this.chargeFromGrid ? DefaultSunSpecModel.S124_ChaGriSet.GRID : DefaultSunSpecModel.S124_ChaGriSet.PV);
		ChannelUtils.setWriteValueIfNotRead(
				this.<IntegerWriteChannel>getSunSpecChannelOrError(DefaultSunSpecModel.S124.IN_OUT_W_RTE_RVRT_TMS),
				this.powerRateRevertTimeoutSeconds);
		this.storageControlSettingsInitialized = true;
	}

	private void setPowerRate(float chargePercentage, float dischargePercentage) throws OpenemsNamedException {
		// Fronius rejects invalid negative charge/discharge windows when both StorCtl bits
		// are enabled; keep the current implementation on the non-negative side.
		this.<FloatWriteChannel>getSunSpecChannelOrError(DefaultSunSpecModel.S124.IN_W_RTE)
				.setNextWriteValue(chargePercentage);
		this.<FloatWriteChannel>getSunSpecChannelOrError(DefaultSunSpecModel.S124.OUT_W_RTE)
				.setNextWriteValue(dischargePercentage);
	}

	private int getDirectionalPowerLimit(int activePower) {
		Integer directionalLimit;
		if (activePower < 0) {
			var allowedChargePower = this.getAllowedChargePower().get();
			directionalLimit = allowedChargePower == null ? null : Math.abs(allowedChargePower);
		} else {
			directionalLimit = this.getAllowedDischargePower().get();
		}

		if (directionalLimit != null && directionalLimit > 0) {
			return directionalLimit;
		}

		var maxApparentPower = this.getMaxApparentPower().get();
		return Math.max(1, maxApparentPower == null ? 0 : maxApparentPower);
	}

	private Integer getBatteryPowerLimit() {
		// In the SunSpec Float storage variant S124.WChaMax is a scaled READ_WRITE point
		// and therefore a FloatWriteChannel, so it must not be read through an Integer
		// channel type (that would throw a ClassCastException every read cycle). Read it
		// type-agnostically and convert to the Integer the ESS power model expects.
		Integer batteryPowerLimit = this.<Channel<?>>getSunSpecChannel(DefaultSunSpecModel.S124.W_CHA_MAX)
				.<Integer>map(channel -> TypeUtils.getAsType(OpenemsType.INTEGER, channel.getNextValue()))
				.orElse(null);
		if (batteryPowerLimit != null && batteryPowerLimit > 0) {
			return batteryPowerLimit;
		}
		return this.getMaxApparentPower().get();
	}

	private FroniusEssControlMode getControlMode(int requestedActivePower) {
		if (requestedActivePower == 0) {
			return FroniusEssControlMode.FOLLOW_SETPOINT;
		}

		// Use the battery-only DC power (not the AC ActivePower, which now includes PV)
		// to detect a charge<->discharge direction flip on the battery itself.
		int currentBatteryPower = this.getDcDischargePower().orElse(0);
		boolean shouldHold = Math.abs(currentBatteryPower) > this.zeroCrossingHoldThresholdWatts
				&& Integer.signum(currentBatteryPower) != Integer.signum(requestedActivePower);
		if (!shouldHold) {
			// Direction matches (or below threshold) — clear any latched timeout and counter.
			if (this.zeroCrossingHoldTimedOut || this.zeroCrossingHoldCycles > 0) {
				this.zeroCrossingHoldTimedOut = false;
				this.zeroCrossingHoldCycles = 0;
				this.channel(FroniusEss.ChannelId.ZERO_CROSSING_HOLD_TIMED_OUT).setNextValue(false);
			}
			return FroniusEssControlMode.FOLLOW_SETPOINT;
		}
		// Sign flip detected. If we already gave up on this transition, stay given up
		// until the device settles (the !shouldHold branch above clears the latch).
		if (this.zeroCrossingHoldTimedOut) {
			return FroniusEssControlMode.FOLLOW_SETPOINT;
		}
		return FroniusEssControlMode.ZERO_CROSSING_HOLD;
	}

	private void setControlMode(FroniusEssControlMode controlMode) {
		this.channel(FroniusEss.ChannelId.CONTROL_MODE).setNextValue(controlMode);
	}

	@Override
	public String debugLog() {
		return new StringBuilder() //
				.append("|SoC:").append(this.getSoc().asString()) //
				.append("|AC:").append(this.getActivePower().asString()) //
				.append("|Bat:").append(this.getDcDischargePower().asString()) //
				.append("|PV:").append(this.pvProductionPower == null ? "?" : this.pvProductionPower + " W") //
				.append("|Req:").append(this.getRequestedActivePowerChannel().value().asString()) //
				.append("|In%:").append(this.getSunSpecChannelValueString(DefaultSunSpecModel.S124.IN_W_RTE)) //
				.append("|Out%:").append(this.getSunSpecChannelValueString(DefaultSunSpecModel.S124.OUT_W_RTE)) //
				.append("|Allowed:").append(this.getAllowedChargePower().asStringWithoutUnit()) //
				.append(";").append(this.getAllowedDischargePower().asString()) //
				.append("|Grid:").append(this.getGridModeChannel().value().asOptionString()) //
				.append("|Mode:").append(this.channel(FroniusEss.ChannelId.CONTROL_MODE).value().asOptionString()) //
				.toString();
	}

	private String getSunSpecChannelValueString(io.openems.edge.bridge.modbus.sunspec.SunSpecPoint point) {
		return this.<Channel<?>>getSunSpecChannel(point).map(c -> c.value().asString()).orElse("?");
	}

	@Override
	public boolean isManaged() {
		return !this.readOnly;
	}

	private Channel<Integer> getChargePowerChannel() {
		return this.channel(FroniusEss.ChannelId.CHARGE_POWER);
	}

	private Channel<Integer> getDischargePowerChannel() {
		return this.channel(FroniusEss.ChannelId.DISCHARGE_POWER);
	}

	private Channel<Integer> getPv1PowerChannel() {
		return this.channel(FroniusEss.ChannelId.PV1_POWER);
	}

	private Channel<Integer> getPv2PowerChannel() {
		return this.channel(FroniusEss.ChannelId.PV2_POWER);
	}

	private Channel<Integer> getRequestedActivePowerChannel() {
		return this.channel(FroniusEss.ChannelId.REQUESTED_ACTIVE_POWER);
	}

	@Override
	public Power getPower() {
		return this.power;
	}

	@Override
	public int getPowerPrecision() {
		return 1;
	}
}