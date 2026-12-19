const test = require('node:test');
const assert = require('node:assert/strict');
const { generateKeyPairSync, sign } = require('node:crypto');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { handler } = require('./authorizer.cjs');

Object.assign(process.env, {
    ISSUER: 'https://test.example/', JWKS: 'https://test.example/jwks', AUDIENCE: 'tickets',
    POLICY: 'B2C_1_s8', SCOPE: 'tickets.access', ROLE_CLAIM: 'extension_TicketRole', SUBJECT_CLAIM: 'sub'
});
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
global.fetch = async url => {
    assert.equal(url, process.env.JWKS);
    return { ok: true, json: async () => ({ keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'demo' }] }) };
};

function token(overrides = {}) {
    const encode = value => Buffer.from(JSON.stringify(value)).toString('base64url');
    const data = encode({ alg: 'RS256', kid: 'demo' }) + '.' + encode({
        iss: process.env.ISSUER, aud: 'tickets', tfp: 'B2C_1_s8', scp: 'tickets.access',
        sub: 'demo', exp: Math.floor(Date.now() / 1000) + 300, extension_TicketRole: 'OPERACION',
        ...overrides
    });
    return data + '.' + sign('RSA-SHA256', Buffer.from(data), privateKey).toString('base64url');
}
function request(routeKey, jwt) {
    return handler({ routeKey, headers: jwt ? { authorization: 'Bearer ' + jwt } : {} });
}

test('Roles exclusivos por ruta', async () => {
    const dl = 'GET /api/tickets/descarga';
    const op = 'POST /api/cola/procesar';
    const both = token({ extension_TicketRole: 'DESCARGA' });
    assert.equal((await request(dl, both)).isAuthorized, true);
    assert.equal((await request(dl, token())).isAuthorized, false);
    assert.equal((await request(op, both)).isAuthorized, false);
    assert.equal((await request(op, token())).isAuthorized, true);
});
test('Rechaza tokens vencidos, alterados y de otros emisores, audiencias o políticas', async () => {
    const route = 'POST /api/tickets';
    assert.equal((await request(route)).isAuthorized, false);
    for (const claims of [{ aud: 'distinto' }, { exp: 10 }, { iss: 'otro' }, { tfp: 'otro' }, { scp: 'openid' }]) {
        assert.equal((await request(route, token(claims))).isAuthorized, false);
    }
    assert.equal((await request(route, token().replace(/\.([^.]+)$/, '.AAAA'))).isAuthorized, false);
});
test('La plantilla protege todas las rutas y despliega el mismo autorizador', () => {
    const stack = require('./gateway.json');
    const source = readFileSync(join(__dirname, 'authorizer.cjs'), 'utf8').replaceAll('\r','').trim();
    assert.equal(stack.Resources.AuthorizerLambda.Properties.Code.ZipFile.trim(), source);
    const routes = Object.values(stack.Resources).filter(r => r.Type === 'AWS::ApiGatewayV2::Route');
    assert.equal(routes.length, 14);
    assert.ok(routes.filter(x=>x.Properties.RouteKey!=='GET /web.html').every(route => route.Properties.AuthorizationType === 'CUSTOM'));
});

test('Cliente compra pero no crea eventos',async()=>{
    const client=token({extension_TicketRole:'DESCARGA'});
    for(const [key,allowed] of [['POST /api/compras',true],['GET /api/eventos',true],['POST /api/eventos',false]])
        assert.equal((await request(key,client)).isAuthorized,allowed);
    assert.equal((await request('POST /api/compras',token())).isAuthorized,false);
});
