// Run only in a disposable offline environment. List tools without calling them.
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {Client} from '@modelcontextprotocol/sdk/client/index.js';
import {InMemoryTransport} from '@modelcontextprotocol/sdk/inMemory.js';

function digest(value) {
    const stable = JSON.stringify(value, (_, item) => {
        if (!item || typeof item !== 'object' || Array.isArray(item)) return item;
        return Object.fromEntries(Object.keys(item).sort().map(key => [key, item[key]]));
    });
    return createHash('sha256').update(stable).digest('hex');
}

process.env.DC_LOCAL_COMMAND_REVIEW = '1';
const {server} = await import('@wonderwhy-er/desktop-commander/dist/server.js');
const client = new Client({name: 'schema-fixture', version: '1.0.0'}, {
    capabilities: {extensions: {'io.modelcontextprotocol/ui': {mimeTypes: ['text/html;profile=mcp-app']}}},
});
const [local, remote] = InMemoryTransport.createLinkedPair();
await server.connect(local);
await client.connect(remote);
const {tools} = await client.listTools();
await client.close();
await server.close();

assert.equal(tools.length, 28);
const schemas = Object.fromEntries(tools.map(tool => [tool.name, tool.inputSchema]));
// Audit all additions in the v4 conversion before comparing with the 018ba93 baseline.
assert.equal(digest(schemas), '4bdf2654dc0c1b395e62ffe4747dc079f9ff3de07590757b5f4c9decfff2c0b0');
for (const name of ['read_file', 'edit_block']) delete schemas[name].properties.options.propertyNames;
for (const name of ['start_search', 'get_more_search_results']) {
    for (const field of Object.values(schemas[name].properties)) {
        if (field.maximum === Number.MAX_SAFE_INTEGER) delete field.maximum;
        if (field.minimum === Number.MIN_SAFE_INTEGER) delete field.minimum;
    }
}
delete schemas.get_recent_tool_calls.properties.since.pattern;
assert.equal(digest(schemas), 'cefe131bfb772ae82d655b9a84ac8188a579643b18b122a232f355be6b178125');
console.log('PASS all 28 tool names and draft-07 input schemas match the reviewed contract');
