/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

public class LocalHttpServerTest {

    private static final String DEVICE = "10.0.30.6";
    private static final String PHONE = "10.0.6.7";

    private static InetAddress select(String device, String... phone) throws UnknownHostException {
        List<InetAddress> addresses = new ArrayList<>();
        for (String address : phone) {
            addresses.add(InetAddress.getByName(address));
        }
        return LocalHttpServer.selectRoutedAddress(InetAddress.getByName(device), addresses);
    }

    @Test
    public void deviceOnAnotherSubnetIsServedOnThePrivateAddress() throws UnknownHostException {
        assertEquals(InetAddress.getByName(PHONE), select(DEVICE, PHONE));
        assertEquals(InetAddress.getByName("192.168.1.7"), select(DEVICE, "192.168.1.7"));
        assertEquals(InetAddress.getByName("172.16.1.7"), select("192.168.2.6", "172.16.1.7"));
    }

    @Test
    public void iPv6AddressesOfThePhoneAreSkipped() throws UnknownHostException {
        assertEquals(InetAddress.getByName(PHONE), select(DEVICE, "fe80::1", "2001:db8::7", "fd00::7", PHONE));
        assertNull(select(DEVICE, "fe80::1", "2001:db8::7", "fd00::7"));
    }

    @Test
    public void publicAddressOfThePhoneIsNotUsed() throws UnknownHostException {
        assertNull(select(DEVICE, "203.0.113.7"));
        // Shared address space of a carrier.
        assertNull(select(DEVICE, "100.64.0.7"));
        assertEquals(InetAddress.getByName(PHONE), select(DEVICE, "203.0.113.7", PHONE));
    }

    @Test
    public void publicOrIPv6DeviceIsNotServed() throws UnknownHostException {
        assertNull(select("203.0.113.6", PHONE));
        assertNull(select("2001:db8::6", PHONE));
        assertNull(select("fd00::6", PHONE));
    }

    @Test
    public void phoneWithoutLocalNetworkDoesNotServe() throws UnknownHostException {
        assertNull(select(DEVICE));
    }
}
