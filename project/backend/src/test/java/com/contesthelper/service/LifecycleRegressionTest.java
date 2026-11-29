package com.contesthelper.service;

import com.contesthelper.config.*;
import com.contesthelper.controller.*;
import com.contesthelper.dto.*;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.net.http.HttpResponse;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LifecycleRegressionTest {
    static Contest contest() {
        var c=new Contest(); c.setId(1L);c.setName("Audit");c.setPrefix("C");c.setFormId(10L);
        c.setStatus("preparing");c.setOjConfigId(2L);c.setOjContestId("C");
        c.setStartTime("2020-01-01T09:00:00+08:00");c.setDuration("5:00:00");c.setFreezeDuration("1:00:00");return c;
    }
    static OjConfig oj() { var o=new OjConfig();o.setId(2L);o.setBaseUrl("https://audit.invalid");o.setUsername("mock");o.setPassword("mock");o.setOjType("domjudge");return o; }
    @SuppressWarnings("unchecked") static HttpResponse<String> response(int code,String body) {
        HttpResponse<String> r=mock(HttpResponse.class);when(r.statusCode()).thenReturn(code);when(r.body()).thenReturn(body);return r;
    }
    @Test void invalidReplacementPreservesOldRegistrationsAndAccounts() {
        var forms=mock(RegistrationFormRepository.class);var records=mock(RegistrationRepository.class);
        var guard=mock(RegistrationFormGuard.class);var acc=mock(ContestAccountRepository.class);
        var form=new RegistrationForm();form.setFields(List.of(Map.of("key","name","label","Name","required",true)));
        when(guard.requireWritable(10L)).thenReturn(form);
        when(records.findIdsByFormIdAndSource(10L,"S")).thenReturn(List.of(100L));
        var ctl=new RegistrationController(forms,records,mock(FieldTemplateRepository.class),mock(ContestRepository.class),mock(SeatAssignmentRepository.class),acc,mock(GroupRoomMappingRepository.class),guard,mock(PushTaskService.class));
        var req=new BulkImportRequest();req.setSource("S");req.setRecords(List.of(Map.of("school","Only")));
        assertThrows(ApiException.class,()->ctl.importRecords(10L,req));
        verify(records,never()).deleteByFormIdAndSource(anyLong(),anyString());verifyNoInteractions(acc);
    }
    @Test void patchValidatesMergedRequiredFields() {
        var forms=mock(RegistrationFormRepository.class);var records=mock(RegistrationRepository.class);var guard=mock(RegistrationFormGuard.class);
        var form=new RegistrationForm();form.setFields(List.of(Map.of("key","name","label","Name","required",true)));
        when(guard.requireWritable(10L)).thenReturn(form);var reg=new Registration();reg.setData(Map.of("name","Old"));
        when(records.findByFormIdAndId(10L,100L)).thenReturn(Optional.of(reg));
        var ctl=new RegistrationController(forms,records,mock(FieldTemplateRepository.class),mock(ContestRepository.class),mock(SeatAssignmentRepository.class),mock(ContestAccountRepository.class),mock(GroupRoomMappingRepository.class),guard,mock(PushTaskService.class));
        var req=new RegistrationUpdate();req.setData(Map.of("name"," "));
        assertThrows(ApiException.class,()->ctl.updateRecord(10L,100L,req));verify(records,never()).save(any());
    }
    @Test void placeholdersAreExcludedFromAvailableSeatsAndSeatsSortByNumber() {
        var seats=mock(SeatRepository.class);var assigned=mock(SeatAssignmentRepository.class);
        var svc=new SeatAssignmentService(mock(ContestRepository.class),mock(RegistrationRepository.class),mock(RegistrationFormRepository.class),mock(GroupRoomMappingRepository.class),mock(ContestRoomRepository.class),mock(RoomRepository.class),seats,assigned,mock(ContestAccountRepository.class));
        var a=new Seat();a.setId(1L);a.setSeatNo(42);var b=new Seat();b.setId(2L);var c=new Seat();c.setId(3L);c.setSeatNo(7);
        when(seats.findByRoomIdOrderBySortOrder(3L)).thenReturn(List.of(a,b,c));
        assertEquals(List.of(c,a),svc.getAvailableSeats(1L,3L));
    }
    @Test void operatorCannotClearRollcallSlotOrReachNewAdminEndpoint() throws Exception {
        for(String path:List.of("/api/rollcall/slots/1","/api/future-management")) {
            var req=new MockHttpServletRequest("DELETE",path);req.getSession().setAttribute(AuthSessionFilter.SESSION_USER_ROLE,"OPERATOR");
            var res=new MockHttpServletResponse();var chain=mock(FilterChain.class);new AdminOnlyFilter().doFilter(req,res,chain);
            assertEquals(403,res.getStatus());verifyNoInteractions(chain);
        }
    }
    @Test void repeatSyncUsesFreezeInstantAndConvertsZonedTime() throws Exception {
        var dj=mock(DomjudgeClient.class);var factory=mock(DomjudgeWebClientFactory.class);var wc=mock(DomjudgeWebClient.class);
        when(factory.get(any(),any(),any(),any())).thenReturn(wc);
        when(wc.updateContestSettings(anyInt(),any())).thenReturn(Map.of("ok",true));
        when(dj.getRaw(any(),any(),any(),any(),anyInt())).thenAnswer(i->response(200,"{\"cid\":9}"));
        var svc=new DomjudgeContestService(dj,factory,mock(ContestRepository.class),mock(OjConfigRepository.class));
        assertEquals(true,svc.createOrUpdateDomjudgeContest(oj(),svc.buildContestJson(contest(),"contest")).get("ok"));
        @SuppressWarnings("unchecked") var cap=org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(wc).updateContestSettings(eq(9),cap.capture());assertEquals("+4:00:00",cap.getValue().get("freezetimeString"));
        assertEquals("2026-10-27 09:00:00 Asia/Shanghai",svc.formatTimeForWeb("2026-10-27T01:00:00Z"));
    }
    @Test void rejectedWebUpdateIsNotReportedAsSynchronized() throws Exception {
        var dj=mock(DomjudgeClient.class);var factory=mock(DomjudgeWebClientFactory.class);var wc=mock(DomjudgeWebClient.class);
        when(factory.get(any(),any(),any(),any())).thenReturn(wc);when(wc.updateContestSettings(anyInt(),any())).thenReturn(Map.of("ok",false,"error","rejected"));
        when(dj.getRaw(any(),any(),any(),any(),anyInt())).thenAnswer(i->response(200,"{\"cid\":9}"));
        var svc=new DomjudgeContestService(dj,factory,mock(ContestRepository.class),mock(OjConfigRepository.class));
        assertEquals(false,svc.createOrUpdateDomjudgeContest(oj(),svc.buildContestJson(contest(),"contest")).get("ok"));
    }
    @Test void cleanupPreservesFailureAndDoesNotDeleteUnownedGlobalResources() throws Exception {
        var cr=mock(ContestRepository.class);var or=mock(OjConfigRepository.class);var ar=mock(ContestAccountRepository.class);var er=mock(ContestOjEntityRepository.class);
        var dj=mock(DomjudgeClient.class);var factory=mock(DomjudgeWebClientFactory.class);var wc=mock(DomjudgeWebClient.class);var c=contest();
        when(cr.findById(1L)).thenReturn(Optional.of(c));when(cr.findLockedById(1L)).thenReturn(Optional.of(c));when(or.findById(2L)).thenReturn(Optional.of(oj()));when(factory.get(any(),any(),any(),any())).thenReturn(wc);
        when(dj.getRaw(any(),any(),any(),any(),anyInt())).thenAnswer(i->{String p=i.getArgument(3);return response(200,p.endsWith("organizations")?"[{\"id\":\"C2School\",\"affilid\":77}]":p.equals("/api/v4/contests/C")?"{\"cid\":9}":"[]");});
        when(wc.deleteContest(9)).thenReturn(Map.of("ok",false,"error","rejected"));
        var svc=new ContestPushService(cr,or,mock(RegistrationFormRepository.class),mock(RegistrationRepository.class),ar,er,mock(GroupRoomMappingRepository.class),dj,factory);
        var out=svc.cleanupContestEntities(1L);assertEquals(1,out.get("failed"));assertEquals("C",c.getOjContestId());
        verify(wc,never()).deleteOrganization(anyInt());verify(er,never()).deleteByContestId(1L);verify(ar,never()).resetPushStateByContestId(1L);
    }
    @Test void cleanupFailureNeverArchives() throws Exception {
        var c=contest();c.setStatus("archiving");var cr=mock(ContestRepository.class);when(cr.findById(1L)).thenReturn(Optional.of(c));when(cr.findLockedById(1L)).thenReturn(Optional.of(c));
        var push=mock(ContestPushService.class);when(push.cleanupContestEntities(1L)).thenReturn(Map.of("deleted",0,"failed",1,"errors",List.of("failure")));
        var tm=mock(PlatformTransactionManager.class);when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());var guard=mock(RegistrationFormGuard.class);
        var svc=new PushTaskService(push,cr,mock(ContestAccountRepository.class),guard,tm,mock(ContestArchiveService.class));svc.startCleanupTask(1L);awaitCleanup(svc);
        assertEquals("finished",c.getStatus());assertEquals("failed",svc.getCleanupStatus(1L).getStatus());verify(guard,never()).freeze(anyLong());
    }
    @Test void cancelledWorkerCannotFinalizeArchive() throws Exception {
        var c=contest();c.setStatus("archiving");var cr=mock(ContestRepository.class);when(cr.findById(1L)).thenReturn(Optional.of(c));when(cr.findLockedById(1L)).thenReturn(Optional.of(c));
        var entered=new CountDownLatch(1);var resume=new CountDownLatch(1);var push=mock(ContestPushService.class);
        when(push.cleanupContestEntities(1L)).thenAnswer(i->{entered.countDown();resume.await(3,TimeUnit.SECONDS);return Map.of("deleted",0,"failed",0,"errors",List.of());});
        var tm=mock(PlatformTransactionManager.class);when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());var guard=mock(RegistrationFormGuard.class);
        var svc=new PushTaskService(push,cr,miscAccounts(),guard,tm,mock(ContestArchiveService.class));svc.startCleanupTask(1L);
        try {assertTrue(entered.await(3,TimeUnit.SECONDS));c.setStatus("finished");} finally {resume.countDown();}
        awaitCleanup(svc);assertEquals("finished",c.getStatus());verify(guard,never()).freeze(anyLong());
    }
    static ContestAccountRepository miscAccounts(){return mock(ContestAccountRepository.class);}
    static void awaitCleanup(PushTaskService svc) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while("running".equals(svc.getCleanupStatus(1L).getStatus())&&System.nanoTime()<end)Thread.sleep(10);
        assertNotEquals("running",svc.getCleanupStatus(1L).getStatus());
    }
    @Test void stableTeamIdRestoresRegistrationData() {
        var cr=mock(ContestRepository.class);var ar=mock(ContestAccountRepository.class);var rr=mock(RegistrationRepository.class);var fr=mock(RegistrationFormRepository.class);
        when(cr.findById(1L)).thenReturn(Optional.of(contest()));var reg=new Registration();reg.setData(Map.of("name","Alice"));
        when(rr.findById(100L)).thenReturn(Optional.of(reg));var a=new ContestAccount();a.setUsername("C001");a.setRegistrationId(100L);
        when(ar.findByContestId(1L)).thenReturn(List.of(a));var svc=new ScoreboardService(cr,mock(OjConfigRepository.class),ar,rr,fr,mock(GroupRoomMappingRepository.class),mock(SeatAssignmentRepository.class),mock(SeatRepository.class),mock(OjScoreboardFactory.class));
        var raw=new OjScoreboardBase.RawScoreboardData(List.of(new OjScoreboardBase.ScoreboardRow(1,"C001",1,250,List.of())),Map.of("C001",new OjScoreboardBase.ScoreboardTeam("C001","School-Alice","School-Alice","School")),List.of(),null,"");
        var row=(Map<?,?>)((List<?>)svc.buildScoreboardData(1L,false,raw).get("rows")).getFirst();assertEquals(Map.of("name","Alice"),row.get("registration_data"));
    }
    @Test void legacySeatReplacementCannotDeleteOccupiedSeats() {
        var rooms=mock(RoomRepository.class);var seats=mock(SeatRepository.class);var sa=mock(SeatAssignmentRepository.class);
        when(rooms.findById(3L)).thenReturn(Optional.of(new Room()));when(seats.findIdsByRoomId(3L)).thenReturn(List.of(31L));when(sa.countActiveBySeatIds(any())).thenReturn(1L);
        var ctl=new RoomsController(rooms,seats,mock(ContestRoomRepository.class),mock(ContestRepository.class),sa);var req=new SeatBatchCreate();req.setMode("manual");req.setLabels(List.of("A1"));
        assertThrows(ApiException.class,()->ctl.replaceSeats(3L,req));verify(seats,never()).deleteByRoomId(3L);
    }

    @Test void independentMedalQuotasAndZeroHaveSameMeaningWithAndWithoutGroups() {
        var score=mock(ScoreboardService.class,CALLS_REAL_METHODS);
        List<Map<String,Object>> rows=new ArrayList<>();
        for(int i=1;i<=10;i++) rows.add(Map.of("rank",i,"num_solved",1,"group","G"));
        var global=score.calculateMedals(rows,Map.of("mode","count","gold",1,"silver",2,"bronze",3));
        var grouped=score.calculateMedals(rows,Map.of("mode","count","groups",Map.of("G",Map.of("gold",1,"silver",2,"bronze",3))));
        assertEquals(6,global.stream().filter(r->r.get("medal")!=null).count());
        assertEquals(global,grouped);
        for(String mode:List.of("percent","count")) {
            assertTrue(score.calculateMedals(rows,Map.of("mode",mode,"groups",Map.of("G",Map.of("gold",0,"silver",0,"bronze",0)))).stream().allMatch(r->r.get("medal")==null));
            assertTrue(score.calculateMedals(rows,Map.of("mode",mode,"gold",0,"silver",0,"bronze",0)).stream().allMatch(r->r.get("medal")==null));
        }
    }

    @Test void aFutureContestCannotBecomeAFormalFinalizedSnapshot() throws Exception {
        var svc=new EventFeedService(mock(AppProperties.class),mock(ContestRepository.class),mock(OjConfigRepository.class),mock(OjScoreboardFactory.class));
        var c=contest();c.setStartTime("2099-01-01T09:00:00+08:00");
        var method=EventFeedService.class.getDeclaredMethod("buildStateData",Contest.class,Map.class,OjScoreboardBase.ScoreboardState.class,boolean.class,EventFeedService.EventFeedBuildResult.class);
        method.setAccessible(true);
        var result=new EventFeedService.EventFeedBuildResult();
        var state=method.invoke(svc,c,null,null,false,result);
        assertNull(state);assertFalse(result.isFinalizedSnapshot());
    }
    @Test void registrationGroupSurvivesEventFeedAndReceivesGroupedMedalBeforeSeating() {
        var c = contest();
        c.setMedalConfig(Map.of("mode", "count", "gold", 0, "silver", 0, "bronze", 0,
                "groups", Map.of("Senior", Map.of("gold", 1, "silver", 0, "bronze", 0))));
        var cr = mock(ContestRepository.class);when(cr.findById(1L)).thenReturn(Optional.of(c));
        var ojs = mock(OjConfigRepository.class);when(ojs.findById(2L)).thenReturn(Optional.of(oj()));
        var forms = mock(RegistrationFormRepository.class);var form = new RegistrationForm();
        form.setSourceGroups(Map.of("S", "Senior"));when(forms.findById(10L)).thenReturn(Optional.of(form));
        var accounts = mock(ContestAccountRepository.class);var account = new ContestAccount();
        account.setAccountType("contest");account.setUsername("C001");account.setRegistrationId(11L);
        when(accounts.findByContestId(1L)).thenReturn(List.of(account));
        var regs = mock(RegistrationRepository.class);var reg = new Registration();reg.setId(11L);reg.setSource("S");
        when(regs.findAllById(any())).thenReturn(List.of(reg));
        var factory = mock(OjScoreboardFactory.class);var adapter = mock(OjScoreboardBase.OjScoreboardAdapter.class);
        when(factory.getScoreboardAdapter("domjudge")).thenReturn(adapter);
        when(adapter.fetchJudgementTypes(any(),any(),any(),any())).thenReturn(OjScoreboardBase.DEFAULT_JUDGEMENT_TYPES);
        when(adapter.fetchSubmissions(any(),any(),any(),any())).thenReturn(List.of(
                new OjScoreboardBase.SubmissionRun("C001","A","4:10:00","AC","s1","AC","j1")));
        var raw = new OjScoreboardBase.RawScoreboardData(List.of(new OjScoreboardBase.ScoreboardRow(1,"C001",1,250,List.of())),
                Map.of("C001",new OjScoreboardBase.ScoreboardTeam("C001","Alice","Alice","School")),
                List.of(new OjScoreboardBase.ScoreboardProblem("A","A","Problem")),
                new OjScoreboardBase.ScoreboardState("2020-01-01T09:00:00+08:00",null,"2020-01-01T14:00:00+08:00",null,"2020-01-01T15:00:00+08:00"),"");
        var scoreboard = new ScoreboardService(cr,ojs,accounts,regs,forms,mock(GroupRoomMappingRepository.class),
                mock(SeatAssignmentRepository.class),mock(SeatRepository.class),factory);
        var pushing = new ContestPushService(cr,ojs,forms,regs,accounts,mock(ContestOjEntityRepository.class),
                mock(GroupRoomMappingRepository.class),mock(DomjudgeClient.class),mock(DomjudgeWebClientFactory.class));
        assertTrue(pushing.computeExpectedGroups(c).containsValue("Senior"));
        var feed = new EventFeedService(new AppProperties(),cr,ojs,factory);feed.setScoreboardService(scoreboard);
        var rendered = feed.renderEventFeed(1L,raw);
        var result = RollcallSnapshotBuilder.assemble(new RollcallDataAssembler(new ObjectMapper()),scoreboard,String.valueOf(rendered.get("content")),c);
        assertEquals("rollboard/1", result.data().get("schema"));
        Map<?,?> meta = (Map<?,?>) result.data().get("meta");
        assertEquals("gold", ((Map<?,?>) meta.get("medalsByTeam")).get("C001"));
        assertEquals("Senior", ((Map<?,?>)((List<?>)result.data().get("teams")).getFirst()).get("group"));
    }

    @Test void explicitNullOjBindingIsDifferentFromOmittedBinding() throws Exception {
        ObjectMapper mapper = new ObjectMapper().setPropertyNamingStrategy(com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE);
        assertTrue(mapper.readValue("{\"oj_config_id\":null}", ContestUpdate.class).isOjConfigIdPresent());
        assertFalse(mapper.readValue("{}", ContestUpdate.class).isOjConfigIdPresent());
    }

    @Test void teamCreationRemainsTrackedWhenUserCreationFails() throws Exception {
        var entities = mock(ContestOjEntityRepository.class);var dj = mock(DomjudgeClient.class);
        var teamResponse = response(201,"C001");var userResponse = response(500,"failure");
        when(dj.postFormRaw(any(),any(),any(),eq("/api/v4/teams"),any(),anyInt())).thenReturn(teamResponse);
        when(dj.postFormRaw(any(),any(),any(),eq("/api/v4/users"),any(),anyInt())).thenReturn(userResponse);
        var service = new ContestPushService(mock(ContestRepository.class),mock(OjConfigRepository.class),
                mock(RegistrationFormRepository.class),mock(RegistrationRepository.class),mock(ContestAccountRepository.class),
                entities,mock(GroupRoomMappingRepository.class),dj,mock(DomjudgeWebClientFactory.class));
        Map<String, Object> task = Map.of("contest_id",1L,"team_id","C001","name","Alice","password","secret");
        Map<?,?> result = org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"pushOne","https://audit.invalid","u","p",task);
        assertEquals(false,result.get("ok"));
        verify(entities).save(argThat(e -> "team".equals(e.getEntityType()) && "C001".equals(e.getEntityId())));
    }

}
