package io.openems.edge.fronius.ess;

import static io.openems.edge.bridge.modbus.api.ElementToChannelConverter.DIRECT_1_TO_1;
import static io.openems.edge.common.type.Phase.SingleOrAllPhase.ALL;
import static io.openems.edge.ess.power.api.Pwr.ACTIVE;
import static io.openems.edge.ess.power.api.Relationship.EQUALS;
import static org.osgi.service.component.annotations.ConfigurationPolicy.REQUIRE;
import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.Map;
import java.util.function.Consumer;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.collect.ImmutableMap;

import io.openems.common.exceptions.OpenemsError.OpenemsNamedException;
import io.openems.common.exceptions.OpenemsException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.sunspec.DefaultSunSpecModel;
import io.openems.edge.bridge.modbus.sunspec.SunSpecModel;
import io.openems.edge.bridge.modbus.sunspec.ess.AbstractSunSpecEss;
import io.openems.edge.common.channel.BooleanWriteChannel;
import io.openems.edge.common.channel.Channel;
import io.openems.edge.common.channel.ChannelUtils;
import io.openems.edge.common.channel.EnumWriteChannel;
import io.openems.edge.common.channel.FloatWriteChannel;
import io.openems.edge.common.channel.IntegerReadChannel;
import io.openems.edge.common.channel.IntegerWriteChannel;
import io.openems.edge.common.channel.value.Value;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.sum.GridMode;
import io.openems.edge.common.taskmanager.Priority;
import io.openems.edge.common.type.TypeUtils;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.ess.power.api.Constraint;
import io.openems.edge.ess.power.api.Power;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "Ess.Fronius.GEN24", //
		immediate = true, //
		configurationPolicy = REQUIRE)
@GenerateTargetsFromReferences("Modbus")
public class FroniusEssImpl extends AbstractSunSpecEss implements FroniusEss {

	private final Logger log = LoggerFactory.getLogger(FroniusEssImpl.class);

	private static final int READ_FROM_MODBUS_BLOCK = 1;

	private static final Map<SunSpecModel, Priority> ACTIVE_MODELS = ImmutableMap.<SunSpecModel, Priority>builder() //
			.put(DefaultSunSpecModel.S_1, Priority.LOW) //
			.put(DefaultSunSpecModel.S_121, Priority.LOW) //
			.put(DefaultSunSpecModel.S_122, Priority.LOW) //
			.put(DefaultSunSpecModel.S_124, Priority.HIGH) //
			.put(DefaultSunSpecModel.S_160, Priority.HIGH) //
			.build();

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
		this.installUpdateActivePower();
		this.setControlMode(FroniusEssControlMode.UNDEFINED);
		if (config.capacity() > 0) {
			this._setCapacity(config.capacity());
		}
	}

	@Deactivate
	protected void deactivate() {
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
		// Per Fronius "Gen24 Primo/Symo Inverter Register Map (Float, storage, ROW)":
		// S160 reports N=4 with module 3 IDStr "StCha" (battery charge) and module 4
		// IDStr "StDisCha" (battery discharge). When validating other GEN24 variants,
		// confirm via S160.MODULE_n_ID_STR before trusting these indices.
		this.mapFirstPointToChannel(FroniusEss.ChannelId.CHARGE_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S160.MODULE_3_DCW);
		this.mapFirstPointToChannel(FroniusEss.ChannelId.DISCHARGE_POWER, DIRECT_1_TO_1,
				DefaultSunSpecModel.S160.MODULE_4_DCW);
		this.installUpdateAllowedPower();
		this.installUpdateGridMode();
		this.installUpdateBatteryConnected();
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

	private void installUpdateActivePower() {
		// Both S160 module 3 (charge) and module 4 (discharge) are read in the same
		// Modbus task, so reading from getNextValue() on either trigger yields the
		// current cycle's pair. Recomputes twice per cycle but converges to the same
		// value.
		Consumer<Value<Integer>> updateActivePower = ignore -> this._setActivePower(TypeUtils.subtract(
				this.getDischargePowerChannel().getNextValue().get(),
				this.getChargePowerChannel().getNextValue().get()));
		this.getChargePowerChannel().onSetNextValue(updateActivePower);
		this.getDischargePowerChannel().onSetNextValue(updateActivePower);
		updateActivePower.accept(this.getChargePowerChannel().getNextValue());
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
		Integer batteryPowerLimit = this.<IntegerReadChannel>getSunSpecChannel(DefaultSunSpecModel.S124.W_CHA_MAX)
				.map(channel -> channel.getNextValue().orElse(null))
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

		int currentActivePower = this.getActivePower().orElse(0);
		boolean shouldHold = Math.abs(currentActivePower) > this.zeroCrossingHoldThresholdWatts
				&& Integer.signum(currentActivePower) != Integer.signum(requestedActivePower);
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
				.append("|L:").append(this.getActivePower().asString()) //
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