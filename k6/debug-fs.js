import { open as fsOpen } from 'k6/experimental/fs';

let fileHandle;
try {
    fileHandle = await fsOpen('./synthetic-ledger.csv');
} catch (e) {
    console.error(`System FS Error: ${e.message}`);
}

export default function () {
    console.log("--- fs.File Introspection ---");
    console.log("typeof fileHandle: " + typeof fileHandle);
    console.log("Object.keys: " + JSON.stringify(Object.keys(fileHandle)));
    console.log("toString: " + fileHandle.toString());

    // Check if it has an fd property
    if (fileHandle.fd !== undefined) {
        console.log("Has fd(): " + fileHandle.fd());
    }

    try {
        console.log("stat size: " + fileHandle.stat().size);
    } catch (e) {
        console.log("stat error: " + e.message);
    }
}
