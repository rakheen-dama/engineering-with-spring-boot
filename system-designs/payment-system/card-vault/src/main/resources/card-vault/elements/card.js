// Runs inside the card iframe, on the payment system's origin. The merchant's page sends {type: "tokenize"}; this
// script sends the card to POST /v1/tokens (on its own origin, the gateway) and answers with the token only.
//   ?pk=      the merchant's publishable key (identifies the merchant; not a secret)
//   ?mode=    hosted: send the fields as they are (over TLS in production)
//             encrypted: encrypt them first with card-vault's public key (RSA-OAEP, SHA-256), so every hop before
//             the vault sees ciphertext
//   ?parent=  the merchant page's origin: the only origin this frame takes messages from and answers to
const params = new URLSearchParams(location.search);
const publishableKey = params.get('pk');
const mode = params.get('mode') === 'encrypted' ? 'encrypted' : 'hosted';
const parentOrigin = params.get('parent');

document.getElementById('note').textContent = mode === 'encrypted'
  ? 'Encrypted in your browser before it is sent.'
  : 'Sent straight to the payment system, not to the shop.';

window.addEventListener('message', async (event) => {
  if (event.origin !== parentOrigin || !event.data || event.data.type !== 'tokenize') {
    return;
  }
  try {
    const [month, year] = document.getElementById('exp').value.split('/').map(s => parseInt(s.trim(), 10));
    const card = {
      number: document.getElementById('number').value.replace(/\s/g, ''),
      expMonth: month,
      expYear: year < 100 ? 2000 + year : year,
      cvc: document.getElementById('cvc').value.trim()
    };
    const body = mode === 'encrypted' ? { encryptedCard: await encrypt(card) } : { card };
    const response = await fetch('/v1/tokens', {
      method: 'POST',
      headers: { 'Authorization': 'Bearer ' + publishableKey, 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
    const json = await response.json();
    parent.postMessage(response.ok
      ? { type: 'token', token: json.id, last4: json.card.last4, brand: json.card.brand }
      : { type: 'error', message: (json.error && json.error.message) || 'card refused' }, parentOrigin);
  } catch (error) {
    parent.postMessage({ type: 'error', message: String(error) }, parentOrigin);
  }
});

async function encrypt(card) {
  const jwk = await (await fetch('/v1/elements/key')).json();
  const key = await crypto.subtle.importKey('jwk', jwk, { name: 'RSA-OAEP', hash: 'SHA-256' }, false, ['encrypt']);
  const ciphertext = await crypto.subtle.encrypt({ name: 'RSA-OAEP' }, key,
    new TextEncoder().encode(JSON.stringify(card)));
  return btoa(String.fromCharCode(...new Uint8Array(ciphertext)));
}
