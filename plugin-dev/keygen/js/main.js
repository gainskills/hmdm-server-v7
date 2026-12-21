const key_base64 = "";   // Private key
const public_key_base64 = "";   // Public key

async function calculateSignature(inputString) {
    await sodium.ready;

    // Encrypt by libsodium sealed box public key
    const seed = sodium.from_base64(key_base64, sodium.base64_variants.ORIGINAL);
	const keyPair = sodium.crypto_sign_seed_keypair(seed);
    const signature = sodium.crypto_sign_detached(sodium.from_string(inputString), keyPair.privateKey);

	// For test
	//const publicKey = sodium.from_base64(public_key_base64, sodium.base64_variants.ORIGINAL);
	//const ok = sodium.crypto_sign_verify_detached(signature, sodium.from_string(inputString), publicKey);
	//alert(ok);
	
    // Prepare Base64
    return sodium.to_base64(signature, sodium.base64_variants.ORIGINAL);
}

async function generateKey(expiryDate, domain, devices, plugins, purchaseLink) {
	var license = "{\"n\":\"" + domain + "\",\"d\":" + devices + ",\"p\":[" + plugins + "]";
	if (expiryDate && expiryDate.trim() !== "") {
	    license += ",\"e\":\"" + expiryDate + "\"";
	}
	if (purchaseLink && purchaseLink.trim() !== "") {
	    license += ",\"l\":\"" + purchaseLink + "\"";
	}
	license += "}";
	license = license.replace(/\s+/g, "");

	var signature = await calculateSignature(license);
	key = "{\"c\":" + JSON.stringify(license) + ",\"s\":\"" + signature + "\"}";
	return key;
}

// Generate a new Ed25519 key pair: the private key is the seed, both are Base64-encoded
async function generateKeyPair() {
    await sodium.ready;
    const seed = sodium.randombytes_buf(sodium.crypto_sign_SEEDBYTES);
    const keyPair = sodium.crypto_sign_seed_keypair(seed);
    return {
        privateKey: sodium.to_base64(seed, sodium.base64_variants.ORIGINAL),
        publicKey: sodium.to_base64(keyPair.publicKey, sodium.base64_variants.ORIGINAL)
    };
}

// Returns an error message if the keys are set incorrectly, or null if they are valid
async function validateKeys() {
    await sodium.ready;
    if (key_base64 === "" || public_key_base64 === "") {
        return "Both key_base64 and public_key_base64 must be set in js/main.js.";
    }
    try {
        const seed = sodium.from_base64(key_base64, sodium.base64_variants.ORIGINAL);
        const keyPair = sodium.crypto_sign_seed_keypair(seed);
        if (sodium.to_base64(keyPair.publicKey, sodium.base64_variants.ORIGINAL) !== public_key_base64) {
            return "The public key does not match the private key in js/main.js.";
        }
    } catch (e) {
        return "The private key in js/main.js is invalid.";
    }
    return null;
}

function setFormEnabled(enabled) {
    $('#generate-form').find('input, textarea, button').not('#input-key').prop('disabled', !enabled);
}

function copyToClipboard(input) {
    const text = input.val();
    if (navigator.clipboard && window.isSecureContext) {
        navigator.clipboard.writeText(text).catch(function () {
            input.select();
            document.execCommand('copy');
        });
    } else {
        input.select();
        document.execCommand('copy');
    }
}

$(document).ready(async function () {

    setFormEnabled(false);
    if (key_base64 === "" && public_key_base64 === "") {
        $('#modal-no-keys').modal('show');
    } else {
        const error = await validateKeys();
        if (error) {
            $('#keys-error').text(error).removeClass('d-none');
        } else {
            setFormEnabled(true);
        }
    }

    $('#btn-generate-keys').on('click', async function () {
        const keys = await generateKeyPair();
        $('#output-private-key').val(keys.privateKey);
        $('#output-public-key').val(keys.publicKey);
        // Open the second dialog after the first one is fully closed
        $('#modal-no-keys').one('hidden.bs.modal', function () {
            $('#modal-keys').modal('show');
        });
        $('#modal-no-keys').modal('hide');
    });

    $('.btn-copy').on('click', function () {
        copyToClipboard($($(this).data('target')));
    });

    $('#generate-form').on('submit', async function (e) {
        e.preventDefault();
        if (await validateKeys()) {
            return;
        }
		const key = await generateKey(
            $('#input-expiry-date').val(),
            $('#input-domain').val(),
            $('#input-devices').val(),
            $('#input-plugins').val(),
	    $('#input-link').val()
        );
        $('#input-key').val(key);
    });
});