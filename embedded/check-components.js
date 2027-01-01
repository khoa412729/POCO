// Run on the fresh tree staged by prepare.dependencies. Only fresh synthetic data.
'use strict';
const assert = require('node:assert/strict');
const {generateKeyPairSync} = require('node:crypto');
const {createRequire} = require('node:module');
const {Readable} = require('node:stream');
const {test} = require('node:test');
const fromDesktop = createRequire(require.resolve('@wonderwhy-er/desktop-commander/package.json'));
const fromExcel = createRequire(fromDesktop.resolve('exceljs'));

test('ExcelJS writes extension rules and reads the same workbook via both readers', async () => {
    const ExcelJS = fromDesktop('exceljs');
    assert.equal(typeof fromExcel('uuid').v4, 'function');
    const workbook = new ExcelJS.Workbook();
    const sheet = workbook.addWorksheet('Fixture');
    sheet.addRows([['Sample', 42], ['B', 71]]);
    sheet.addConditionalFormatting({
        ref: 'B1:B2',
        rules: [{type: 'iconSet', iconSet: '3Stars', cfvo: [
            {type: 'percent', value: 0}, {type: 'percent', value: 33}, {type: 'percent', value: 67},
        ]}],
    });
    const bytes = await workbook.xlsx.writeBuffer();
    const read = new ExcelJS.Workbook();
    await read.xlsx.load(bytes);
    assert.equal(read.getWorksheet('Fixture').getCell('B1').value, 42);
    const rows = [];
    // The streaming reader uses unzipper. The regular reader uses JSZip.
    const stream = new ExcelJS.stream.xlsx.WorkbookReader(Readable.from([bytes]));
    for await (const tab of stream) {
        for await (const row of tab) rows.push(row.values.slice(1));
    }
    assert.deepEqual(rows, [['Sample', 42], ['B', 71]]);
});

test('glob reads this fixture and keeps archiver-utils on its own API', async () => {
    const {glob} = fromDesktop('glob');
    assert.deepEqual(await glob('check-components.js', {cwd: __dirname}), ['check-components.js']);
    const fromArchiver = createRequire(fromExcel.resolve('archiver'));
    const fromUtils = createRequire(fromArchiver.resolve('archiver-utils'));
    assert.equal(typeof fromUtils('glob'), 'function');
});

test('enrollment dependency can create a local request with an ephemeral key', () => {
    const forge = fromDesktop('node-forge');
    const {privateKey} = generateKeyPairSync('rsa', {modulusLength: 2048});
    const key = forge.pki.privateKeyFromPem(privateKey.export({type: 'pkcs1', format: 'pem'}));
    const csr = forge.pki.createCertificationRequest();
    csr.publicKey = forge.pki.setRsaPublicKey(key.n, key.e);
    csr.setSubject([{name: 'commonName', value: 'fixture.invalid'}]);
    csr.sign(key, forge.md.sha256.create());
    assert.equal(forge.pki.certificationRequestFromPem(forge.pki.certificationRequestToPem(csr)).verify(), true);
});

test('Desktop Commander preserves tool inputs and unsupported-parameter warnings on Zod 4', async () => {
    const {pathToFileURL} = require('node:url');
    const load = name => import(pathToFileURL(require.resolve('@wonderwhy-er/desktop-commander/dist/' + name)));
    const {toolArgSchemas: tools} = await load('tools/schemas.js');
    const {getSupportedParams, detectUnsupportedParams} = await load('utils/unsupportedParams.js');
    const {zodToJsonSchema} = await load('desktop-schema.mjs');
    assert.equal(Object.keys(tools).length, 26);
    for (const [name, input] of Object.entries(tools)) {
        const schema = zodToJsonSchema(input);
        assert.equal(input.type, 'object', name);
        assert.equal(schema.type, 'object', name);
        assert.equal(schema.additionalProperties, false, name);
        assert.deepEqual(Object.keys(schema.properties), Object.keys(input.shape), name);
        assert.deepEqual(getSupportedParams(input), Object.keys(input.shape), name);
        assert.deepEqual(detectUnsupportedParams({extra_fixture: 0}, input), ['extra_fixture'], name);
    }
    const start = zodToJsonSchema(tools.start_process);
    assert.equal(start.properties.command.type, 'string');
    assert.equal(start.properties.timeout_ms.type, 'number');
    assert.deepEqual(start.required, ['command', 'timeout_ms']);
    assert.equal(tools.start_process.safeParse({command: 'fixture'}).success, false);
    assert.equal(tools.read_file.parse({path: 'fixture', options: {sheet: 'A'}}).options.sheet, 'A');
    assert.equal(tools.edit_block.safeParse({file_path: 'fixture'}).success, false);
    assert.equal(tools.track_ui_event.safeParse({event: 'fixture', params: {k: []}}).success, false);
    assert.equal(tools.kill_process.safeParse({pid: 0}).success, false);
    assert.equal(tools.start_search.safeParse({path: 'fixture', pattern: 'a', maxResults: -1}).success, false);
    assert.equal(tools.write_pdf.parse({path: 'fixture', content: '[{"type":"delete","pageIndexes":[1]}]'})
        .content[0].type, 'delete');
});
