const { createPublicKey, verify } = require('node:crypto');

const denied = { isAuthorized: false };
let cache = { keys: [], until: 0 };

async function jwk(kid) {
    if (Date.now() < cache.until) {
        return cache.keys.find(key => key.kid === kid);
    }
    const response = await fetch(process.env.JWKS, { signal: AbortSignal.timeout(2500) });
    if (!response.ok) throw new Error('JWKS request failed');
    cache = { keys: (await response.json()).keys, until: Date.now() + 60_000 };
    return cache.keys.find(key => key.kid === kid);
}

exports.handler = async (event) => {
    try {
        const authorization = event.headers?.authorization ?? '';
        const credential = /^Bearer ([\w.-]+)$/i.exec(authorization)?.[1];
        if (!credential || credential.length > 12000) return denied;
        const parts = credential.split('.');
        if (parts.length !== 3 || parts.some(part => !part)) return denied;
        const [headerPart, payloadPart, signature] = parts;
        const header = JSON.parse(Buffer.from(headerPart, 'base64url'));
        if (header.alg !== 'RS256' || typeof header.kid !== 'string') return denied;
        const key = await jwk(header.kid);
        if (!key || key.kty !== 'RSA' || (key.use && key.use !== 'sig')) return denied;
        if (!verify('RSA-SHA256', Buffer.from(headerPart + '.' + payloadPart),
                createPublicKey({ key, format: 'jwk' }), Buffer.from(signature, 'base64url'))) return denied;
        const claims = JSON.parse(Buffer.from(payloadPart, 'base64url'));
        const now = Date.now() / 1000;
        const policy = claims.tfp ?? claims.acr;
        const subject = claims[process.env.SUBJECT_CLAIM];
        const role = claims[process.env.ROLE_CLAIM];
        const expectedRole = event.routeKey === 'GET /api/tickets/descarga' ? 'DESCARGA' : 'OPERACION';
        return { isAuthorized: claims.iss === process.env.ISSUER
            && [claims.aud].flat().includes(process.env.AUDIENCE)
            && Number.isFinite(claims.exp) && claims.exp > now
            && (claims.nbf === undefined || (Number.isFinite(claims.nbf) && claims.nbf <= now))
            && typeof policy === 'string' && policy.toLowerCase() === process.env.POLICY.toLowerCase()
            && typeof claims.scp === 'string' && claims.scp.split(/\s+/).includes(process.env.SCOPE)
            && typeof subject === 'string' && subject.trim().length > 0 && subject.length <= 150
            && (event.routeKey === 'GET /api/eventos' ? ['OPERACION','DESCARGA'].includes(role)
                : event.routeKey === 'POST /api/compras' ? role === 'DESCARGA' : role === expectedRole) };
    } catch {
        return denied;
    }
};
