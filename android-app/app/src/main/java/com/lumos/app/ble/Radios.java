/*
 * Lumos - android-app/app / Where the host gets its three Bluetooth radios: the device's own, unless a test says otherwise.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-AND-005, TRS-TST-001
 * ADRs: ADR-002
 * Threading: main-safe (a factory; each radio keeps its own threading)
 * Notes: G1 step 1 (docs/plans/g1-two-person-journey.md). AppHost built its
 * advertiser, scanner and link radio inline, so no test could put a second
 * person in front of the real app. The iPhone bootstrap already takes a
 * Radios value; this is Android's twin. DEVICE builds exactly what the host
 * built before - AndroidBleAdvertiser, AndroidBleScanner, AndroidGattLink -
 * and is the only factory the app ever uses: AppHost.setRadiosForTest is
 * called from the instrumented-test source set alone, and a null resets it.
 */

package com.lumos.app.ble;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/** The host's three radios. */
public interface Radios {

    /**
     * @param adapter the phone's Bluetooth adapter, or null when it has none
     * @return the advertiser Visible Nearby drives
     */
    BleAdvertiser advertiser(BluetoothAdapter adapter);

    /**
     * @param adapter the phone's Bluetooth adapter, or null when it has none
     * @param clock milliseconds
     * @return the scanner the duty cycle runs
     */
    BleScanner scanner(BluetoothAdapter adapter, LongSupplier clock);

    /**
     * @param context any context
     * @param bluetooth the Bluetooth service, or null when the phone has none
     * @param executor the links' executor
     * @param retries schedules the links' retries
     * @param clock milliseconds
     * @return the link radio discovery connects through
     */
    LinkRadio link(
            Context context, BluetoothManager bluetooth, Executor executor, TaskScheduler retries, LongSupplier clock);

    /** The phone's own radios: what the host built before this seam existed. */
    Radios DEVICE = new Radios() {
        @Override
        public BleAdvertiser advertiser(final BluetoothAdapter adapter) {
            return new AndroidBleAdvertiser(adapter);
        }

        @Override
        public BleScanner scanner(final BluetoothAdapter adapter, final LongSupplier clock) {
            return new AndroidBleScanner(adapter, clock);
        }

        @Override
        public LinkRadio link(
                final Context context,
                final BluetoothManager bluetooth,
                final Executor executor,
                final TaskScheduler retries,
                final LongSupplier clock) {
            return new AndroidGattLink(context, bluetooth, executor, retries, clock);
        }
    };
}
