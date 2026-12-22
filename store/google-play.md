# TCW Control 4.1.0 – Google Play listing

Texts from the specification (tcw-control-specification-bg-r4.0-20261215), adjusted to the
decisions of 2026-12-22: TCW242 and TCW260 are not in this version (they go to the future app
with HTTPS support).

## What's new (release notes, en-US, max 500 characters)

- Improved compatibility with newer Android versions.
- Security improvements.
- Added security information and recommendations for safe remote access.
- Added information about the product lifecycle and support period.

## Short description (max 80 characters)

Monitor and control Teracom TCW Ethernet controllers from your phone.

## Full description

TCW Control allows you to monitor and control your Teracom Ethernet controllers directly from your mobile device. Simply enter the IP address and HTTP port of your controller to access sensor readings, monitor inputs and control relay outputs.

**Requirements**

- Your TCW controller must have the latest firmware version, available at www.teracomsystems.com.
- Your TCW controller must have a static IP address.

**Features**

- Monitor sensor values.
- Monitor analog and digital inputs.
- Control relay outputs.
- Assign custom descriptions to monitored parameters.

**Typical applications**

- Home automation
- Environmental monitoring
- Heating and cooling system control
- Remote equipment monitoring and control

**Supported devices**

- TCW122B-CM
- TCW181B-CM
- TCW240
- TCW241
- TCW220
- TCW210-TH

**Security Notice**

TCW Control communicates with devices using unencrypted HTTP. User credentials, monitoring data and control commands may be intercepted or modified during transmission.

We strongly recommend that you do not expose your controllers directly to the Internet. For remote access, use a secure VPN connection to the router behind which the controller is installed.

Do not use this application for safety-critical applications or applications where unauthorized or unintended relay operation could result in injury or damage.

**Product Lifecycle Notice**

TCW Control will remain available for download by new users until November 30, 2027.

Security and operating system compatibility updates will continue until December 31, 2030. No new functionality is planned.

After this date, existing installations may continue to operate, but no further updates will be provided.

For more information, visit www.teracomsystems.com.

## Screenshots (phone, portrait)

Take them on a phone with the 4.1.0 release build, light theme, using the demo units
(TCW241 212.25.45.120:60241 and TCW240 212.25.45.120:60189):

1. **My Devices** – the device list with at least two devices online (e.g. TCW241 and TCW240).
2. **Monitoring** – the TCW241 detail screen scrolled to sensors and analog inputs.
3. **Monitoring and Control** – a detail screen showing digital inputs and the relays with ON/OFF and Pulse.
4. **Security Notice** – Settings → About → Security Notice (or right after adding a device).
5. **Product Lifecycle Notice** – Settings → About → Product Lifecycle Notice.
