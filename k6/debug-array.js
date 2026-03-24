import { SharedArray } from 'k6/data';

const sharedPayload = new SharedArray('csv', function () {
    return [open('./synthetic-ledger.csv', 'b')];
});

export default function () {
    const csvData = sharedPayload[0];

    console.log("Type of csvData: " + typeof csvData);
    console.log("Is ArrayBuffer? " + (csvData instanceof ArrayBuffer));
    console.log("Keys: " + JSON.stringify(Object.keys(csvData)));
    console.log(" byteLength: " + csvData.byteLength);
    console.log(" length: " + csvData.length);

    // Attempt ArrayBuffer view
    try {
        const view = new Uint8Array(csvData);
        console.log(" Uint8Array created! byteLength = " + view.byteLength);
    } catch (e) {
        console.log(" Could not create Uint8Array: " + e.message);
    }
}
