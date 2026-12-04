package com.deepwater.amber;

import com.deepwater.common.web.PrivateImages;
import com.deepwater.platform.security.SignedInAccount;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Amber's REST API. Same Deepwater sign-in as Echo and Harbor, but nothing here works until the person
 * has created an Amber profile, and other members are addressed only by their Amber member id.
 */
@RestController
@RequestMapping("/api/v1/amber")
public class AmberController {
    private final AmberService amber;
    private final AmberConnections connections;
    private final AmberMeetings meetings;
    private final AmberModeration moderation;

    public AmberController(
            AmberService amber, AmberConnections connections, AmberMeetings meetings, AmberModeration moderation) {
        this.amber = amber;
        this.connections = connections;
        this.meetings = meetings;
        this.moderation = moderation;
    }

    @GetMapping("/profile")
    AmberService.MyProfile profile(@AuthenticationPrincipal SignedInAccount me) {
        return amber.profile(me.id());
    }

    @PutMapping("/profile")
    AmberService.MyProfile save(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody AmberService.ProfileInput body) {
        return amber.save(me.id(), body);
    }

    /** Leave Amber. The Deepwater account, Echo and Harbor stay. */
    @DeleteMapping("/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@AuthenticationPrincipal SignedInAccount me) {
        amber.leave(me.id());
    }

    @GetMapping("/suggestions")
    List<AmberService.Suggestion> suggestions(@AuthenticationPrincipal SignedInAccount me) {
        return amber.suggestions(me.id());
    }

    /** Not now: the person comes back in suggestions after 30 days. They are never told. */
    @PostMapping("/suggestions/{memberId}/pass")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void pass(@AuthenticationPrincipal SignedInAccount me, @PathVariable String memberId) {
        amber.decide(me.id(), memberId, "PASS");
    }

    /** Never suggest this person again. They are never told. */
    @PostMapping("/suggestions/{memberId}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void hide(@AuthenticationPrincipal SignedInAccount me, @PathVariable String memberId) {
        amber.decide(me.id(), memberId, "HIDE");
    }

    @PostMapping("/invitations")
    AmberConnections.InvitationView invite(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody MemberRequest body) {
        return connections.invite(me.id(), body.memberId());
    }

    @GetMapping("/invitations")
    AmberConnections.Invitations invitations(@AuthenticationPrincipal SignedInAccount me) {
        return connections.invitations(me.id());
    }

    @PostMapping("/invitations/{id}/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        connections.respond(me.id(), id, true);
    }

    @PostMapping("/invitations/{id}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decline(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        connections.respond(me.id(), id, false);
    }

    @PostMapping("/invitations/{id}/withdraw")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        connections.withdraw(me.id(), id);
    }

    @GetMapping("/connections")
    List<AmberConnections.ConnectionView> connections(@AuthenticationPrincipal SignedInAccount me) {
        return connections.connections(me.id());
    }

    @GetMapping("/connections/{id}/messages")
    List<AmberConnections.Message> messages(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return connections.messages(me.id(), id);
    }

    @PostMapping("/connections/{id}/messages")
    AmberConnections.Message send(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MessageRequest body) {
        return connections.send(me.id(), id, body.body());
    }

    /** Ends a conversation for both. The optional body {"note": "NOT_A_MATCH"} sends one of the fixed kind goodbyes. */
    @PostMapping("/connections/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leaveConnection(
            @AuthenticationPrincipal SignedInAccount me,
            @PathVariable String id,
            @RequestBody(required = false) LeaveRequest body) {
        connections.leave(me.id(), id, body == null ? null : body.note());
    }

    /** Conversations the other person closed with a kind note in the last 30 days. */
    @GetMapping("/connections/closed")
    List<AmberConnections.ClosedView> closed(@AuthenticationPrincipal SignedInAccount me) {
        return connections.closed(me.id());
    }

    // ---------------------------------------------------------------- safe meeting

    /** The meeting plan of this conversation that is still ahead, or {"meeting": null}. */
    @GetMapping("/connections/{id}/meeting")
    AmberMeetings.Current meeting(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return meetings.current(me.id(), id);
    }

    /** Proposes a public place and a time (ISO instant). Replaces any earlier plan in this conversation. */
    @PostMapping("/connections/{id}/meeting")
    AmberMeetings.MeetingView proposeMeeting(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody MeetingRequest body) {
        return meetings.propose(me.id(), id, body.place(), body.startsAt());
    }

    @PostMapping("/meetings/{id}/accept")
    AmberMeetings.MeetingView acceptMeeting(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return meetings.respond(me.id(), id, true);
    }

    @PostMapping("/meetings/{id}/decline")
    AmberMeetings.MeetingView declineMeeting(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return meetings.respond(me.id(), id, false);
    }

    @PostMapping("/meetings/{id}/cancel")
    AmberMeetings.MeetingView cancelMeeting(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return meetings.cancel(me.id(), id);
    }

    /** Makes or updates this person's private link for one trusted contact. Optional body {"checkInBy": ISO instant}. */
    @PostMapping("/meetings/{id}/safety-link")
    AmberMeetings.MeetingView safetyLink(
            @AuthenticationPrincipal SignedInAccount me,
            @PathVariable String id,
            @RequestBody(required = false) SafetyLinkRequest body) {
        return meetings.safetyLink(me.id(), id, body == null ? null : body.checkInBy());
    }

    /** "I'm home safe." */
    @PostMapping("/meetings/{id}/check-in")
    AmberMeetings.MeetingView checkIn(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return meetings.checkIn(me.id(), id);
    }

    /** For the trusted contact: no sign-in, the unguessable token is the key. Expires 48 hours after the meeting starts. */
    @GetMapping("/safety-links/{token}")
    AmberMeetings.TrustedView trusted(@PathVariable String token) {
        return meetings.trusted(token);
    }

    /** Another member's photo, when this viewer may see it (see AmberService.photo). */
    @GetMapping("/members/{memberId}/photos/{photoId}")
    ResponseEntity<byte[]> photo(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String memberId, @PathVariable String photoId) {
        return PrivateImages.jpeg(amber.photo(me.id(), memberId, photoId));
    }

    @PostMapping("/safety/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void block(@AuthenticationPrincipal SignedInAccount me, @RequestBody MemberRequest body) {
        amber.block(me.id(), body.memberId());
    }

    @PostMapping("/safety/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(@AuthenticationPrincipal SignedInAccount me, @RequestBody ReportRequest body) {
        amber.report(me.id(), body.memberId(), body.reason(), body.note());
    }

    /** Open reports for the reviewer (for now the teacher account). */
    @GetMapping("/moderation/reports")
    @PreAuthorize("hasRole('TEACHER')")
    List<AmberModeration.ReportView> reports() {
        return moderation.openReports();
    }

    /** DISMISS closes the report; REMOVE takes the reported person out of Amber for good. */
    @PostMapping("/moderation/reports/{id}")
    @PreAuthorize("hasRole('TEACHER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@PathVariable String id, @RequestBody DecisionRequest body) {
        moderation.decide(id, body == null ? null : body.action());
    }

    record MemberRequest(String memberId) {}

    record MessageRequest(String body) {}

    record ReportRequest(String memberId, String reason, String note) {}

    record DecisionRequest(String action) {}

    record LeaveRequest(String note) {}

    record MeetingRequest(String place, String startsAt) {}

    record SafetyLinkRequest(String checkInBy) {}
}
