// Checks the server's readiness probe every few seconds. Once the server reports READY,
// the page reloads, and the server sends a reload of this page on to the login page.
const CHECK_EVERY_MS = 10000;
const READY_URL = new URL('../health/ready', window.location.href);

async function serverIsReady() {
    try {
        const response = await fetch(READY_URL, { cache: 'no-store' });
        if (!response.ok) {
            return false;
        }
        const body = await response.json();
        return body.status === 'READY';
    } catch {
        // the server is down or restarting
        return false;
    }
}

async function waitForServer() {
    if (await serverIsReady()) {
        window.location.reload();
        return;
    }
    setTimeout(waitForServer, CHECK_EVERY_MS);
}

setTimeout(waitForServer, CHECK_EVERY_MS);
