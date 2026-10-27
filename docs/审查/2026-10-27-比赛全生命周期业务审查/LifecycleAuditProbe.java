import com.contesthelper.config.*;
import com.contesthelper.controller.*;
import com.contesthelper.dto.*;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.contesthelper.service.*;
import com.contesthelper.util.SeatAvailabilityCalculator;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.servlet.FilterChain;
import org.springframework.mock.web.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Read-only business audit: mocks all repositories/HTTP; files go to a fresh OS temp directory.
 * CONFIRMED means the CURRENT DEFECT was observed, not that the desired behavior passed.
 * Run with the backend's compiled classes and test dependency classpath; no DB/OJ required. */
@SuppressWarnings({"unchecked", "deprecation"})
class LifecycleAuditProbe {
    static int confirmed;
    static void check(boolean value, String evidence) {
        if (!value) throw new AssertionError(evidence);
        System.out.println("CONFIRMED " + (++confirmed) + ": " + evidence);
    }
    static Contest contest() {
        var c = new Contest(); c.setId(1L); c.setFormId(10L); c.setPrefix("C");
        c.setName("Audit"); c.setStatus("preparing"); c.setOjConfigId(2L); c.setOjContestId("C");
        c.setStartTime("2099-01-01T09:00:00+08:00"); c.setDuration("5:00:00"); c.setFreezeDuration("1:00:00");
        return c;
    }
    static OjConfig oj() {
        var o = new OjConfig(); o.setId(2L); o.setBaseUrl("https://audit.invalid");
        o.setUsername("mock"); o.setPassword("mock"); o.setOjType("domjudge"); return o;
    }
    static HttpResponse<String> response(int status, String body) {
        @SuppressWarnings("unchecked") HttpResponse<String> r = mock(HttpResponse.class);
        when(r.statusCode()).thenReturn(status); when(r.body()).thenReturn(body); return r;
    }
    static void registration() {
        var forms = mock(RegistrationFormRepository.class); var records = mock(RegistrationRepository.class);
        var contests = mock(ContestRepository.class); var sa = mock(SeatAssignmentRepository.class);
        var acc = mock(ContestAccountRepository.class); var guard = mock(RegistrationFormGuard.class);
        var ctl = new RegistrationController(forms, records, mock(FieldTemplateRepository.class), contests,
                sa, acc, mock(GroupRoomMappingRepository.class), guard);
        var form = new RegistrationForm(); form.setFields(List.of(Map.of("key","name","label","Name","required",true)));
        when(guard.requireWritable(10L)).thenReturn(form);
        when(records.findIdsByFormIdAndSource(10L,"S")).thenReturn(List.of(100L));
        when(contests.findByFormId(10L)).thenReturn(List.of(contest()));
        var req = new BulkImportRequest(); req.setSource("S"); req.setRecords(List.of(Map.of("school","Only")));
        var result = ctl.importRecords(10L,req);
        verify(records).deleteByFormIdAndSource(10L,"S");
        verify(acc).deleteByContestIdInAndRegistrationIdIn(List.of(1L),List.of(100L));
        check(result.getSuccessCount()==0 && result.getErrorCount()==1,
                "all-invalid replacement import still deletes the old registrations, seats and contest accounts");
        var reg = new Registration(); reg.setId(100L); reg.setFormId(10L); reg.setData(Map.of("name","Old"));
        when(records.findByFormIdAndId(10L,100L)).thenReturn(Optional.of(reg));
        when(records.save(any())).thenAnswer(i->i.getArgument(0));
        var update = new RegistrationUpdate(); update.setData(Map.of("name",""));
        clearInvocations(acc);
        ctl.updateRecord(10L,100L,update);
        verifyNoInteractions(acc);
        check("".equals(reg.getData().get("name")),
                "record PATCH accepts an empty required name and does not refresh derived contest account names");
    }
    static void seats() {
        var cr = mock(ContestRepository.class); var rr = mock(RegistrationRepository.class);
        var fr = mock(RegistrationFormRepository.class); var gm = mock(GroupRoomMappingRepository.class);
        var ctr = mock(ContestRoomRepository.class); var rooms = mock(RoomRepository.class);
        var sr = mock(SeatRepository.class); var sa = mock(SeatAssignmentRepository.class);
        var ar = mock(ContestAccountRepository.class);
        var svc = new SeatAssignmentService(cr,rr,fr,gm,ctr,rooms,sr,sa,ar);
        var c = contest(); var form = new RegistrationForm(); form.setSourceGroups(Map.of());
        var reg1 = new Registration(); reg1.setId(100L); var reg2 = new Registration(); reg2.setId(101L);
        var room = new Room(); room.setId(3L); room.setName("R");
        var link = new ContestRoom(); link.setRoomId(3L);
        var numbered = new Seat(); numbered.setId(31L); numbered.setRoomId(3L); numbered.setSeatNo(42);
        var placeholder = new Seat(); placeholder.setId(32L); placeholder.setRoomId(3L); placeholder.setSeatNo(null);
        when(cr.findById(1L)).thenReturn(Optional.of(c)); when(fr.findById(10L)).thenReturn(Optional.of(form));
        when(rr.findByFormIdOrderByIdAsc(10L)).thenReturn(List.of(reg1,reg2));
        when(ctr.findByContestId(1L)).thenReturn(List.of(link)); when(rooms.findById(3L)).thenReturn(Optional.of(room));
        when(sr.findByRoomIdOrderBySortOrder(3L)).thenReturn(List.of(numbered,placeholder));
        when(sa.save(any())).thenAnswer(i->{SeatAssignment a=i.getArgument(0);a.setId(90L+a.getRegistrationId());return a;});
        var out = svc.assignSeatsForContest(1L,false,"sequential");
        var cap = org.mockito.ArgumentCaptor.forClass(SeatAssignment.class); verify(sa,times(2)).save(cap.capture());
        check(SeatAvailabilityCalculator.compute(List.of(numbered,placeholder)).assignable
                        && out.get("assigned_count").equals(2) && cap.getAllValues().get(1).getSeatId().equals(32L),
                "a mixed room assigns a competitor to a placeholder seat with seat_no=null");
        var pushed = new ContestAccount(); pushed.setRegistrationId(100L); pushed.setSeatAssignmentId(7L); pushed.setPushStatus("pushed");
        when(ar.findByContestId(1L)).thenReturn(List.of(pushed));
        when(ar.findByContestIdAndSeatAssignmentIdIsNullAndRegistrationIdIsNotNull(1L))
                .thenAnswer(i -> pushed.getSeatAssignmentId()==null ? List.of(pushed) : List.of());
        clearInvocations(ar); svc.assignSeatsForContest(1L,true,"sequential");
        verify(ar).clearSeatAssignmentIdForPending(1L); verify(ar,never()).save(any());
        check(pushed.getSeatAssignmentId().equals(7L),
                "force reassign clears only pending account links; pushed/failed non-null links cannot enter relinking query");
        var mappingSvc = new ContestRoomMappingService(cr,ctr,rooms,gm,fr,rr,sa,ar);
        org.springframework.test.util.ReflectionTestUtils.setField(mappingSvc,"entityManager",mock(EntityManager.class));
        clearInvocations(gm,sa,ar); mappingSvc.updateContestRooms(1L,List.of());
        verifyNoInteractions(gm,sa,ar);
        check(true,"removing all contest rooms never checks or cleans group mappings, assignments or account links");
    }
    static void syncTimes() throws Exception {
        var dj = mock(DomjudgeClient.class); var factory = mock(DomjudgeWebClientFactory.class); var wc=mock(DomjudgeWebClient.class);
        when(factory.get(any(),any(),any(),any())).thenReturn(wc);
        when(dj.getRaw(anyString(),anyString(),anyString(),anyString(),anyInt())).thenAnswer(i -> response(200,"{\"cid\":9}"));
        var svc = new DomjudgeContestService(dj,factory,mock(ContestRepository.class),mock(OjConfigRepository.class));
        svc.createOrUpdateDomjudgeContest(oj(),svc.buildContestJson(contest(),"contest"));
        @SuppressWarnings("unchecked") var cap = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(wc).updateContestSettings(eq(9),cap.capture());
        check("+1:00:00".equals(cap.getValue().get("freezetimeString")),
                "repeat sync sends freeze at start+1h for a 5h contest whose freeze duration is 1h (expected start+4h)");
        check("2026-10-27 01:00:00 Asia/Shanghai".equals(svc.formatTimeForWeb("2026-10-27T01:00:00Z")),
                "Web time formatting relabels UTC 01:00 as Shanghai 01:00 without converting to 09:00");
    }
    @SuppressWarnings("unchecked") static void feedAndMedals() throws Exception {
        var cr=mock(ContestRepository.class); var or=mock(OjConfigRepository.class); var factory=mock(OjScoreboardFactory.class);
        var adapter=mock(OjScoreboardBase.OjScoreboardAdapter.class); var c=contest();
        when(cr.findById(1L)).thenReturn(Optional.of(c)); when(or.findById(2L)).thenReturn(Optional.of(oj()));
        when(factory.getScoreboardAdapter("domjudge")).thenReturn(adapter);
        var raw=new OjScoreboardBase.RawScoreboardData(List.of(),Map.of("C001",new OjScoreboardBase.ScoreboardTeam("C001","X","X","")),
                List.of(new OjScoreboardBase.ScoreboardProblem("p1","A","A")),
                new OjScoreboardBase.ScoreboardState(null,null,null,null,null),"");
        when(adapter.fetchScoreboard(any(),any(),any(),any(),eq(false))).thenReturn(raw);
        when(adapter.fetchSubmissions(any(),any(),any(),any())).thenReturn(List.of(new OjScoreboardBase.SubmissionRun("C001","p1","4:10:00","correct","s1","AC","j1")));
        when(adapter.fetchJudgementTypes(any(),any(),any(),any())).thenReturn(OjScoreboardBase.DEFAULT_JUDGEMENT_TYPES);
        var feed=new EventFeedService(mock(AppProperties.class),cr,or,factory);
        var rendered=feed.renderEventFeed(1L,null); String content=(String)rendered.get("content");
        check(Boolean.TRUE.equals(rendered.get("finalized_snapshot")) && content.contains("2099-01-01"),
                "a not-started contest is marked finalized/user_confirmed_snapshot without checking time or asking for confirmation");
        var assembled=new RollcallDataAssembler(new ObjectMapper()).assemble(content,"Audit");
        var team=((List<Map<String,Object>>)assembled.data().get("teams")).getFirst();
        var score=mock(ScoreboardService.class,CALLS_REAL_METHODS);
        c.setMedalConfig(Map.of("mode","count","groups",Map.of("G",Map.of("gold",1,"silver",0,"bronze",0))));
        var ctl=new RollcallController(cr,score,feed,mock(ScoreboardCacheService.class),new RollcallDataAssembler(new ObjectMapper()),mock(RollcallSlotService.class));
        var preview=(Map<String,Object>)ctl.previewContest(1L).get("data");
        check("".equals(team.get("group")) && ((Map<?,?>)preview.get("medals")).get("C001")==null,
                "production renderEventFeed overload emits no groups/team group_ids; grouped rollcall awards no medal to solved team");
        List<Map<String,Object>> rows=new ArrayList<>();
        for(int i=1;i<=10;i++) rows.add(Map.of("team_id","T"+i,"rank",i,"num_solved",1,"group","G"));
        var global=score.calculateMedals(rows,Map.of("mode","count","gold",1,"silver",2,"bronze",3));
        var grouped=score.calculateMedals(rows,Map.of("mode","count","groups",Map.of("G",Map.of("gold",1,"silver",2,"bronze",3))));
        long a=global.stream().filter(r->r.get("medal")!=null).count(),b=grouped.stream().filter(r->r.get("medal")!=null).count();
        check(a==3 && b==6,"same medal counts 1/2/3 award 3 people globally versus 6 in grouped mode");
        var zero=score.calculateMedals(rows,Map.of("mode","count","groups",Map.of("G",Map.of("gold",0,"silver",0,"bronze",0))));
        check(zero.stream().filter(r->r.get("medal")!=null).count()==3,"group medal quotas 0/0/0 still award one gold, silver and bronze");
    }
    static void cleanup() throws Exception {
        var cr=mock(ContestRepository.class); var or=mock(OjConfigRepository.class); var ar=mock(ContestAccountRepository.class);
        var entities=mock(ContestOjEntityRepository.class); var dj=mock(DomjudgeClient.class);
        var factory=mock(DomjudgeWebClientFactory.class); var wc=mock(DomjudgeWebClient.class); var c=contest();
        when(cr.findById(1L)).thenReturn(Optional.of(c)); when(or.findById(2L)).thenReturn(Optional.of(oj()));
        when(factory.get(any(),any(),any(),any())).thenReturn(wc);
        when(dj.getRaw(anyString(),anyString(),anyString(),anyString(),anyInt())).thenAnswer(i->{
            String path=i.getArgument(3);
            if(path.equals("/api/v4/organizations")) return response(200,"[{\"id\":\"C2School\",\"affilid\":77}]");
            if(path.equals("/api/v4/contests/C")) return response(200,"{\"cid\":9}");
            return response(200,"[]");
        });
        when(wc.deleteContest(9)).thenReturn(Map.of("ok",false,"error","mock failure"));
        when(wc.deleteOrganization(77)).thenReturn(Map.of("ok",false,"error","mock failure"));
        var svc=new ContestPushService(cr,or,mock(RegistrationFormRepository.class),mock(RegistrationRepository.class),ar,entities,
                mock(GroupRoomMappingRepository.class),dj,factory);
        var out=svc.cleanupContestEntities(1L);
        verify(wc).deleteOrganization(77);
        check(true,"cleanup prefix C attempts to delete unrelated C2School organization");
        verify(entities).deleteByContestId(1L); verify(ar).resetPushStateByContestId(1L);
        check(out.get("failed").equals(0) && out.get("deleted").equals(2) && c.getOjContestId()==null,
                "failed Web delete results count as two successes and erase OJ IDs/tracking");
        var push=mock(ContestPushService.class); var guard=mock(RegistrationFormGuard.class);
        var tm=mock(PlatformTransactionManager.class); when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        c.setStatus("archiving"); when(push.cleanupContestEntities(1L)).thenReturn(Map.of("deleted",0,"failed",1,"errors",List.of("failure")));
        var tasks=new PushTaskService(push,cr,ar,guard,tm); tasks.startCleanupTask(1L);
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(tasks.getCleanupStatus(1L).getStatus().equals("running") && System.nanoTime()<end) Thread.sleep(10);
        check(c.getStatus().equals("archived") && tasks.getCleanupStatus(1L).getStatus().equals("completed"),
                "cleanup failed=1 still archives contest and freezes its registration form");
        // Deterministic cancellation race: worker pauses, operator changes archiving to finished, worker resumes.
        var entered=new CountDownLatch(1); var resume=new CountDownLatch(1); c.setStatus("archiving");
        when(push.cleanupContestEntities(1L)).thenAnswer(i->{entered.countDown();resume.await(5,TimeUnit.SECONDS);return Map.of("deleted",0,"failed",0,"errors",List.of());});
        tasks.startCleanupTask(1L); if(!entered.await(5,TimeUnit.SECONDS)) throw new AssertionError("worker not entered");
        c.setStatus("finished"); resume.countDown(); end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(tasks.getCleanupStatus(1L).getStatus().equals("running") && System.nanoTime()<end) Thread.sleep(10);
        check(c.getStatus().equals("archived"),"operator cancellation archiving->finished does not stop worker; worker overwrites status back to archived");
    }
    static void auth() throws Exception {
        var req=new MockHttpServletRequest("DELETE","/api/rollcall/slots/1"); req.setServletPath("/api/rollcall/slots/1");
        req.getSession().setAttribute(AuthSessionFilter.SESSION_USER_ID,8L);
        req.getSession().setAttribute(AuthSessionFilter.SESSION_USER_ROLE,"OPERATOR");
        var chain=mock(FilterChain.class); var res=new MockHttpServletResponse(); new AdminOnlyFilter().doFilter(req,res,chain);
        verify(chain).doFilter(req,res);
        check(res.getStatus()==200,"OPERATOR can pass AdminOnlyFilter for DELETE /api/rollcall/slots/1");
    }
    static void identityAndExport() {
        var cr=mock(ContestRepository.class); var ar=mock(ContestAccountRepository.class);
        var rr=mock(RegistrationRepository.class); var fr=mock(RegistrationFormRepository.class);
        var sa=mock(SeatAssignmentRepository.class); var sr=mock(SeatRepository.class); var rooms=mock(RoomRepository.class);
        var c=contest(); when(cr.findById(1L)).thenReturn(Optional.of(c));
        var form=new RegistrationForm(); form.setFields(List.of(Map.of("key","name","label","Name")));
        when(fr.findById(10L)).thenReturn(Optional.of(form));
        var reg=new Registration(); reg.setId(100L); reg.setData(Map.of("name","Alice"));
        when(rr.findById(100L)).thenReturn(Optional.of(reg)); when(rr.findAllByIds(any())).thenReturn(List.of(reg));
        var acc=new ContestAccount(); acc.setRegistrationId(100L); acc.setUsername("C001"); acc.setDisplayName("School-Alice");
        acc.setAccountType("contest"); acc.setSeatAssignmentId(7L); when(ar.findByContestId(1L)).thenReturn(List.of(acc));
        var scoreboard=new ScoreboardService(cr,mock(OjConfigRepository.class),ar,rr,fr,mock(GroupRoomMappingRepository.class),sa,sr,mock(OjScoreboardFactory.class));
        var raw=new OjScoreboardBase.RawScoreboardData(List.of(new OjScoreboardBase.ScoreboardRow(1,"C001",1,250,List.of())),
                Map.of("C001",new OjScoreboardBase.ScoreboardTeam("C001","School-Alice","School-Alice","School")),List.of(),null,"");
        var payload=scoreboard.buildScoreboardData(1L,false,raw);
        var row=(Map<?,?>)((List<?>)payload.get("rows")).getFirst();
        check(((Map<?,?>)row.get("registration_data")).isEmpty(),
                "scoreboard ignores matching team_id=C001 and looks up display/name, losing linked registration data");
        var warm=new ContestAccount(); warm.setUsername("C-001"); warm.setAccountType("warmup"); warm.setSeatAssignmentId(7L); warm.setRegistrationId(100L);
        when(ar.findByContestIdOrderByIdAsc(1L)).thenReturn(List.of(acc,warm));
        var assign=new SeatAssignment(); assign.setId(7L); assign.setSeatId(31L);
        when(sa.findByContestId(1L)).thenReturn(List.of(assign));
        var seat=new Seat(); seat.setId(31L); seat.setRoomId(3L); seat.setLabel("A1"); seat.setSeatNo(42);
        when(sr.findAllById(any())).thenReturn(List.of(seat)); var room=new Room();room.setId(3L);room.setName("R");
        when(rooms.findAllById(any())).thenReturn(List.of(room));
        var exporter=new ContestExportService(cr,ar,sa,sr,rooms,rr,fr,mock(AppProperties.class));
        var grouped=exporter.getAssignmentsGroupedByRoom(1L,null);
        var entries=(List<?>)grouped.getFirst().get("assignments");
        check(entries.size()==2 && "A1".equals(((Map<?,?>)entries.getFirst()).get("seat_label")),
                "print export mixes contest/warmup accounts as two rows at coordinate A1 and never exposes assigned seat_no=42");
    }
    static void legacyRoomReplacement() {
        var rooms=mock(RoomRepository.class); var seats=mock(SeatRepository.class); var sa=mock(SeatAssignmentRepository.class);
        var room=new Room(); room.setId(3L); when(rooms.findById(3L)).thenReturn(Optional.of(room));
        when(seats.findIdsByRoomId(3L)).thenReturn(List.of(31L)); when(sa.countActiveBySeatIds(any())).thenReturn(1L);
        var controller=new RoomsController(rooms,seats,mock(ContestRoomRepository.class),mock(ContestRepository.class),sa);
        var request=new SeatBatchCreate(); request.setMode("manual"); request.setLabels(List.of("A1"));
        controller.replaceSeats(3L,request);
        verify(seats).deleteByRoomId(3L); verify(sa,never()).countActiveBySeatIds(any());
        check(true,"legacy PUT room/seats deletes seats without the active-assignment guard used by DELETE and SeatService");
    }
    public static void main(String[] args) throws Exception {
        registration(); seats(); syncTimes(); feedAndMedals(); cleanup(); auth(); identityAndExport(); legacyRoomReplacement();
        System.out.println("TOTAL_CONFIRMED="+confirmed);
    }
}
