package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpawnChoiceRequestTests {
    @Test void repeatConfirmCannotQueueAnotherSearchOrRepeatAMove() {
        var request=new SpawnChoiceService.Request();
        assertTrue(request.begin());
        assertFalse(request.begin());
        assertTrue(request.searching());
        assertTrue(request.commit());
        assertFalse(request.keep());
        assertFalse(request.commit());
        assertFalse(request.begin());
        request.close();
        assertFalse(request.retry());
        assertFalse(request.begin());
    }

    @Test void keepWinsBeforeSearchOrBetweenSearchAndCommit() {
        for(boolean started:new boolean[]{false,true}) {
            var request=new SpawnChoiceService.Request();
            if(started) assertTrue(request.begin());
            assertTrue(request.keep());
            assertFalse(request.searching());
            assertFalse(request.commit());
            assertFalse(request.retry());
            assertFalse(request.begin());
        }
    }

    @Test void failedSearchAllowsRetryAndOldTasksCannotOwnANewOffer() {
        var first=new SpawnChoiceService.Request();
        assertTrue(first.begin());
        assertTrue(first.retry());
        assertTrue(first.begin());
        first.close(); // server stop
        var next=new SpawnChoiceService.Request();
        assertTrue(next.begin());
        assertFalse(first.commit());
        assertFalse(first.retry());
        assertFalse(first.begin());
        assertFalse(next.begin());
        assertTrue(next.commit());
    }

    @Test void onlyOneRefusalMayReopenAPendingRequest() {
        var request=new SpawnChoiceService.Request();
        assertFalse(request.retry());
        assertTrue(request.begin());
        assertTrue(request.retry());
        assertFalse(request.retry());
        assertTrue(request.begin(),"retry directly from the refusal");
        assertFalse(request.begin(),"the retry already owns this offer");
        assertTrue(request.commit());
    }

    @Test void keepDuringLookupIsVisibleOnTheServerBeforeCommit() throws Exception {
        var request=new SpawnChoiceService.Request();
        var entered=new java.util.concurrent.CountDownLatch(1);
        var resume=new java.util.concurrent.CountDownLatch(1);
        assertTrue(request.begin());
        var task=new java.util.concurrent.FutureTask<Boolean>(()->{
            assertTrue(request.searching());
            entered.countDown();
            assertTrue(resume.await(10,java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(request.searching());
            return request.commit();
        });
        Thread.ofPlatform().daemon(true).start(task);
        try {
            assertTrue(entered.await(10,java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(request.keep());
        } finally {
            resume.countDown();
        }
        assertFalse(task.get(10,java.util.concurrent.TimeUnit.SECONDS));
    }

    @Test void retiredLookupCannotPublishOrRetireItsReplacement() {
        var old=new SpawnChoiceService.Request();
        assertFalse(old.retireSearch());
        assertTrue(old.begin());
        assertTrue(old.retireSearch());
        var next=new SpawnChoiceService.Request();
        assertTrue(next.begin());
        assertFalse(old.retry());
        assertFalse(old.commit());
        assertTrue(next.commit());
        assertFalse(next.retireSearch());
    }
}
