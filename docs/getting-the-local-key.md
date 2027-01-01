# Getting a device's local key (one time)

PowerWatch talks to your meter directly over Wi-Fi. The device encrypts that traffic with a
per-device **local key**. Tuya only gives it out through its cloud, so you fetch it once.
After that, the cloud is never used again (free, no quota).

The key changes if you remove and re-pair the device in Smart Life. Fetch it again then.

## Steps

1. Create a free account at <https://platform.tuya.com> and pick the data center that matches
   your Smart Life region (check Smart Life > Me > Settings > Account and Security > Region).
2. Cloud > Development > Create Cloud Project. Industry: Smart Home. Development method: Smart Home.
   Add the API services "Authorization Token Management" and "Device Status Notification"
   (and "IoT Core" if offered).
3. Project > Devices > Link App Account > Add App Account. Scan the QR code with Smart Life
   (Me > top-right scan icon). Your devices now appear under All Devices.
4. Open the device list. For each device note: **Device ID** and **Local Key**
   (Device Details, or API Explorer > Get Device Information by ID: field `local_key`).
5. In PowerWatch: + > enter name, device ID, IP, local key. Pick the protocol version, tap
   **Test connection**.

## Finding IP and protocol version

- Tap **Find devices on my Wi-Fi**. It lists devices broadcasting on the LAN with IP, ID and version.
- Otherwise use your router's client list. Give the meter a DHCP reservation so the IP stays fixed
  (PowerWatch also re-discovers a moved IP by itself).
- Version is usually 3.5 for new devices, 3.3 or 3.4 for older ones. If the test fails, try the others.

## Notes

- The phone must be on the same Wi-Fi/LAN as the meter.
- Some meters allow only one local connection at a time. PowerWatch keeps one
  open while live monitoring is on, so a second phone or another local tool may not be able to connect.
