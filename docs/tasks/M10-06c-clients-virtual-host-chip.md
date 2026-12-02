# Clients tab: virtual host chip and the two-chip queue header (optional)

Milestone: M10    Depends on: M10-06 merged    Size: S    Owner may drop it.

## Goal
In "One queue or stream" the user chooses the virtual host and then the queue, as drawn in `Access.dc.html` (`cl-queue`: a "Virtual host" chip and a "Queue" chip), instead of the profile's own virtual host and one "/orders orders" line.

## Why
`M10-06` review (architect, 2026-12-02): the picker reads only the profile's virtual host (`ClientsQueueLoader`, `src.vhost`). A user who can see several virtual hosts (whoami lists them, `M10-05`/`Who am I`) cannot look at a queue of another one.

## Scope
In: a virtual host chip fed by the vhost list `whoami` already returns (no new call); `ClientsQueueLoader.open(vhost)` reads that host (same rules: lazy, 10 pages, streams left out, sorted, failure gives an empty list, no banner); two chips as drawn; the queue loader is re-read when the source changes while the mode is queue (today the user must pick the mode again); the connection control's refresh (`AccessRefreshTarget`) also refreshes the loader (idea from step 4).
Out: stream rows (`M10-07`), any new broker call, any new text beyond the chip labels already in the mockup.

## Acceptance
- `ClientsQueueLoaderTest`: reads the chosen host, not the profile's; a changed source re-reads when wanted.
- `ClientsTabUiTest`: `clientsVhostPicker` with `clientsVhostOption:<vhost>` (calls a new event `vhostChosen`), `clientsQueuePicker` unchanged; no control that closes or reads (the existing scan).
- Screenshot `cl-queue` compared by eye with the mockup.

## Design notes
`core/access` loader, `ui/access/ClientsTab.kt`, `ClientsEventsAdapter`. Queue names only, through `src.topology.queues` (read-only GET), no message path.

## MCP
None: UI-only; the MCP tool `caerbannog_list_clients` stays in `M10-08`.

## Open points
Owner: drop or keep (only matters with several virtual hosts).

## Definition of done
Tests first and passing, no unrelated changes, README line.
