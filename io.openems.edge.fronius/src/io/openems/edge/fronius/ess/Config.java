package io.openems.edge.fronius.ess;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(name = "ESS Fronius GEN24", //
		description = "Implements a Fronius GEN24 battery as Energy Storage System.")
@interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "ess0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Read-Only mode", description = "In Read-Only mode no charge/discharge commands are sent to the inverter")
	boolean readOnly() default true;

	@AttributeDefinition(name = "Modbus-ID", description = "ID of Modbus bridge.")
	String modbus_id() default "modbus0";

	@AttributeDefinition(name = "Modbus Unit-ID", description = "The Unit-ID of the Modbus device.")
	int modbusUnitId() default 1;

	@AttributeDefinition(name = "Capacity", description = "Battery capacity in Wh. If zero, keep the device-reported value.")
	int capacity() default 0;

	@AttributeDefinition(name = "Charge From Grid", description = "Enable charging from grid via S124.ChaGriSet.")
	boolean chargeFromGrid() default false;

	@AttributeDefinition(name = "Power Rate Revert Timeout [s]", description = "Value for S124.InOutWRte_RvrtTms. Use 0 to keep the setpoint active until the next OpenEMS write.")
	int powerRateRevertTimeoutSeconds() default 0;

	@AttributeDefinition(name = "Zero-Crossing Hold Threshold [W]", description = "If current active power is above this threshold and the requested sign flips, hold at 0 W until the battery crosses zero.")
	int zeroCrossingHoldThresholdWatts() default 10;

	@AttributeDefinition(name = "Zero-Crossing Hold Max Cycles", description = "Give up the zero-crossing hold after this many consecutive cycles, raise a warning, and apply the requested direction anyway. Use 0 to hold indefinitely.")
	int zeroCrossingHoldMaxCycles() default 20;

	String webconsole_configurationFactory_nameHint() default "ESS Fronius GEN24 [{id}]";
}