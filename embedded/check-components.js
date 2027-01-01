// Optional after a clean npm ci --ignore-scripts. Only fresh synthetic data.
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

test('Desktop Commander publishes required fields through its schema converter', async () => {
    const {pathToFileURL} = require('node:url');
    const schemas = require.resolve('@wonderwhy-er/desktop-commander/dist/tools/schemas.js');
    const {StartProcessArgsSchema} = await import(pathToFileURL(schemas));
    const schema = fromDesktop('zod-to-json-schema').zodToJsonSchema(StartProcessArgsSchema);
    assert.equal(schema.properties.command.type, 'string');
    assert.equal(schema.properties.timeout_ms.type, 'number');
    assert.ok(schema.required.includes('command') && schema.required.includes('timeout_ms'));
});
