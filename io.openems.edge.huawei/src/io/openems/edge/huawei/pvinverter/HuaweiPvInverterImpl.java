package io.openems.edge.huawei.pvinverter;

import static io.openems.edge.bridge.modbus.api.ElementToChannelConverter.SCALE_FACTOR_1;
import static io.openems.edge.bridge.modbus.api.ElementToChannelConverter.SCALE_FACTOR_2;
import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import org.osgi.service.component.ComponentContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;

import io.openems.common.channel.AccessMode;
import io.openems.common.exceptions.OpenemsException;
import io.openems.common.referencetarget.GenerateTargetsFromReferences;
import io.openems.common.types.MeterType;
import io.openems.edge.bridge.modbus.api.AbstractOpenemsModbusComponent;
import io.openems.edge.bridge.modbus.api.BridgeModbus;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.bridge.modbus.api.ModbusProtocol;
import io.openems.edge.bridge.modbus.api.element.DummyRegisterElement;
import io.openems.edge.bridge.modbus.api.element.SignedDoublewordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedDoublewordElement;
import io.openems.edge.bridge.modbus.api.element.UnsignedWordElement;
import io.openems.edge.bridge.modbus.api.task.FC3ReadRegistersTask;
import io.openems.edge.bridge.modbus.api.task.FC6WriteRegisterTask;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.modbusslave.ModbusSlave;
import io.openems.edge.common.modbusslave.ModbusSlaveTable;
import io.openems.edge.common.taskmanager.Priority;
import io.openems.edge.meter.api.ElectricityMeter;
import io.openems.edge.pvinverter.api.ManagedSymmetricPvInverter;

@Designate(ocd = Config.class, factory = true)
@Component(//
		name = "PV-Inverter.Huawei", //
		immediate = true, //
		configurationPolicy = ConfigurationPolicy.REQUIRE, //
		property = { //
				"type=PRODUCTION" //
		})
@GenerateTargetsFromReferences("Modbus")
public class HuaweiPvInverterImpl extends AbstractOpenemsModbusComponent implements HuaweiPvInverter,
		ManagedSymmetricPvInverter, ElectricityMeter, ModbusComponent, OpenemsComponent, ModbusSlave {

	@Override
	@Reference(//
			policy = STATIC, policyOption = GREEDY, cardinality = MANDATORY, //
			target = "(&(id=${config.modbus_id})(enabled=true))")
	protected void setModbus(BridgeModbus modbus) {
		super.setModbus(modbus);
	}

	private Config config;

	public HuaweiPvInverterImpl() {
		super(//
				OpenemsComponent.ChannelId.values(), //
				ModbusComponent.ChannelId.values(), //
				ElectricityMeter.ChannelId.values(), //
				ManagedSymmetricPvInverter.ChannelId.values(), //
				HuaweiPvInverter.ChannelId.values());
	}

	@Activate
	void activate(ComponentContext context, Config config) throws OpenemsException {
		this.config = config;
		super.activate(context, config.id(), config.alias(), config.enabled(), config.modbusUnitId());

		this._setMaxApparentPower(config.maxApparentPower());
		ElectricityMeter.calculatePhasesFromActivePower(this);
		ElectricityMeter.calculateSumCurrentFromPhases(this);
		ElectricityMeter.calculateAverageVoltageFromPhases(this);
	}

	@Override
	@Deactivate
	protected void deactivate() {
		super.deactivate();
	}

	@Override
	protected ModbusProtocol defineModbusProtocol() {
		// Huawei SUN2000 inverter register map (per Huawei "Solar Inverter Modbus
		// Interface Definitions"). The whole measurement block 32064..32089 is read in
		// one task (verified the device accepts the full block). Power/current registers
		// are signed Int32; voltages/frequency are unsigned U16. Scale factors convert to
		// OpenEMS units: voltage->mV (x100), current->mA (raw), frequency->mHz (x10),
		// energy->Wh (x10). The earlier 32274/32290 map did not exist on this device
		// (32290 -> Illegal Data Address; the 32274 block read back all-zeros).
		final var protocol = new ModbusProtocol(this, //
				new FC3ReadRegistersTask(32064, Priority.HIGH, //
						this.m(HuaweiPvInverter.ChannelId.INPUT_POWER, new SignedDoublewordElement(32064)), // W
						this.m(HuaweiPvInverter.ChannelId.VOLTAGE_L1_L2, new UnsignedWordElement(32066), SCALE_FACTOR_2),
						this.m(HuaweiPvInverter.ChannelId.VOLTAGE_L2_L3, new UnsignedWordElement(32067), SCALE_FACTOR_2),
						this.m(HuaweiPvInverter.ChannelId.VOLTAGE_L3_L1, new UnsignedWordElement(32068), SCALE_FACTOR_2),
						this.m(ElectricityMeter.ChannelId.VOLTAGE_L1, new UnsignedWordElement(32069), SCALE_FACTOR_2),
						this.m(ElectricityMeter.ChannelId.VOLTAGE_L2, new UnsignedWordElement(32070), SCALE_FACTOR_2),
						this.m(ElectricityMeter.ChannelId.VOLTAGE_L3, new UnsignedWordElement(32071), SCALE_FACTOR_2),
						this.m(ElectricityMeter.ChannelId.CURRENT_L1, new SignedDoublewordElement(32072)), // mA
						this.m(ElectricityMeter.ChannelId.CURRENT_L2, new SignedDoublewordElement(32074)), // mA
						this.m(ElectricityMeter.ChannelId.CURRENT_L3, new SignedDoublewordElement(32076)), // mA
						new DummyRegisterElement(32078, 32079), // peak active power of current day
						this.m(ElectricityMeter.ChannelId.ACTIVE_POWER, new SignedDoublewordElement(32080)), // W
						this.m(ElectricityMeter.ChannelId.REACTIVE_POWER, new SignedDoublewordElement(32082)), // var
						new DummyRegisterElement(32084, 32084), // power factor
						this.m(ElectricityMeter.ChannelId.FREQUENCY, new UnsignedWordElement(32085), SCALE_FACTOR_1),
						new DummyRegisterElement(32086, 32089)), // efficiency, temperature, insulation, status
				// Accumulated energy yield (U32, kWh gain 100 -> Wh via SCALE_FACTOR_1)
				new FC3ReadRegistersTask(32106, Priority.LOW, //
						this.m(ElectricityMeter.ChannelId.ACTIVE_PRODUCTION_ENERGY,
								new UnsignedDoublewordElement(32106), //
								SCALE_FACTOR_1)));

		if (!this.config.readOnly()) {
			// The Write Task will fail if the Inverter sleeps during the night.
			this.addPowerListener();
			protocol.addTask(//
					new FC6WriteRegisterTask(40235, //
							this.m(HuaweiPvInverter.ChannelId.HUAWEI_ACTIVE_POWER_LIMIT, new UnsignedWordElement(40235), //
									SCALE_FACTOR_2)));
		}

		return protocol;
	}

	private void addPowerListener() {
		// Catch sleeping inverter and sets Write to null to avoid a Modbus Fault.
		this.getActivePowerLimitChannel().onSetNextWrite(value -> {
			var powerLimit = this.getActivePower().orElse(0) > 0 ? value : null;
			this.getHuaweiActivePowerLimitChannel().setNextWriteValue(powerLimit);
		});
	}

	@Override
	public String debugLog() {
		return "L:" + this.getActivePower().asString();
	}

	@Override
	public ModbusSlaveTable getModbusSlaveTable(AccessMode accessMode) {
		return new ModbusSlaveTable(//
				OpenemsComponent.getModbusSlaveNatureTable(accessMode), //
				ElectricityMeter.getModbusSlaveNatureTable(accessMode), //
				ManagedSymmetricPvInverter.getModbusSlaveNatureTable(accessMode));
	}

	@Override
	public MeterType getMeterType() {
		return MeterType.PRODUCTION;
	}
}
