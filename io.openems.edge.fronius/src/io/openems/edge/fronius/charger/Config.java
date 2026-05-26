package io.openems.edge.fronius.charger;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(//
		name = "Charger Fronius GEN24", //
		description = "Implements the PV/MPPT charger of a Fronius GEN24 hybrid inverter.")
@interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "charger0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Fronius GEN24 ESS-ID", description = "ID of the Fronius GEN24 ESS this charger belongs to.")
	String ess_id() default "ess0";

	String webconsole_configurationFactory_nameHint() default "Charger Fronius GEN24 [{id}]";

}
