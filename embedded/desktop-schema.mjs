// Staged beside Desktop Commander 0.3.6's server.js only.
import {toJSONSchema} from 'zod';

export function zodToJsonSchema(schema) {
    return toJSONSchema(schema, {
        target: 'draft-07',
        // Avoid turning inputs with defaults into required parameters.
        io: 'input',
        override({zodSchema, jsonSchema}) {
            if (zodSchema.type === 'object') {
                // This server advertises closed objects, plus explicit pass-through PDF options.
                if (zodSchema.def.catchall?.type === 'unknown') jsonSchema.additionalProperties = true;
                else jsonSchema.additionalProperties ??= false;
            }
        },
    });
}
