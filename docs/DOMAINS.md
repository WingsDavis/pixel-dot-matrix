# Domain Protection

Named profiles retain normalized domain rules and the selected profile. Rules
cover the exact hostname and its subdomains, not lookalike suffixes. Input uses
IDN/STD3 ASCII normalization, case folding and one optional trailing dot. Invalid
labels, credentials, ports and wildcards cannot enter an edited active matcher.
Names are 1-64 characters. The default profile cannot be deleted.

## Activation and Overrides

The application-scoped timer runtime observes protection preferences and running
focus state. Automatic protection does not activate for idle, paused or break
timers and does not require the phone screen to remain open. The selected profile
is read for every query, so editing or selecting it takes effect without restart.

Manual enable remains independent of session automation. Manual disable during a
focus session suppresses automatic activation for that session, including process
recreation. A new focus session or an explicit automation setting change clears
that suppression. VPN consent must be granted through the phone before enabling.
Background start restrictions can still deny activation; the app reports failure
rather than claiming protection is active.

Temporary unblock persists an absolute expiry, bounded to 24 hours. The normal
button grants 10 minutes and records a protection-override incident. Every DNS
query checks expiry, including after process recreation; no Activity timer is
needed to resume blocking. Imported settings do not restore an old unblock.

## Coverage and Privacy

This is a DNS-only local VPN, not a general traffic filter, tunnel, encryption
service or security product. Allowed UDP DNS queries go to Google Public DNS
(`8.8.8.8`). DNS-over-HTTPS, DNS-over-TLS, direct IP connections, alternate DNS and
TCP DNS are not blocked by this implementation. The service routes only the
virtual local DNS address, not the phone's other traffic. Apps may cache earlier
answers. A successful service start is not proof that an app cannot reach a site.

## Verification

Automated checks cover profile persistence, normalization, boundary matching,
temporary expiry/recreation, manual overrides and runtime automation without a
ViewModel. Packet/forwarding tests use a local UDP peer, not the public resolver.
Actual VPN consent/revocation, radio transitions, OS background policies and
network/app behavior require physical-device checks. No deployment is implied.
