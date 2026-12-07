package com.navercorp.pinpoint.web.filter;

import com.navercorp.pinpoint.common.server.bo.AnnotationBo;
import com.navercorp.pinpoint.common.server.bo.SpanBo;
import com.navercorp.pinpoint.common.server.bo.SpanChunkBo;
import com.navercorp.pinpoint.common.server.bo.SpanEventBo;
import com.navercorp.pinpoint.common.server.bo.SpanOwner;
import com.navercorp.pinpoint.common.server.bo.TraceSourceType;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.AnnotationKeyFactory;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.ServiceTypeProperty;
import com.navercorp.pinpoint.loader.service.AnnotationKeyRegistryService;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import com.navercorp.pinpoint.web.TestTraceUtils;
import com.navercorp.pinpoint.common.server.uid.Service;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import static com.navercorp.pinpoint.web.TestTraceUtils.BACKEND_TYPE_CODE;
import static com.navercorp.pinpoint.web.TestTraceUtils.BACKEND_TYPE_NAME;
import static com.navercorp.pinpoint.web.TestTraceUtils.MESSAGE_QUEUE_TYPE_CODE;
import static com.navercorp.pinpoint.web.TestTraceUtils.MESSAGE_QUEUE_TYPE_NAME;
import static com.navercorp.pinpoint.web.TestTraceUtils.RPC_TYPE_CODE;
import static com.navercorp.pinpoint.web.TestTraceUtils.TOMCAT_TYPE_CODE;
import static com.navercorp.pinpoint.web.TestTraceUtils.TOMCAT_TYPE_NAME;
import static com.navercorp.pinpoint.web.TestTraceUtils.UNKNOWN_TYPE_NAME;
import static com.navercorp.pinpoint.web.TestTraceUtils.USER_TYPE_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author emeroad
 */
public class LinkFilterTest {

    private static final int RPC_ANNOTATION_CODE = -1;
    private static final String RPC_ANNOTATION_NAME = "rpc.url";

    private final Logger logger = LogManager.getLogger(this.getClass());

    private final ServiceTypeRegistryService serviceTypeRegistryService = TestTraceUtils.mockServiceTypeRegistryService();
    private final AnnotationKeyRegistryService annotationKeyRegistryService = mockAnnotationKeyRegistryService();

    private AnnotationKeyRegistryService mockAnnotationKeyRegistryService() {
        final AnnotationKey rpcUrlAnnotationKey = AnnotationKeyFactory.of(RPC_ANNOTATION_CODE, RPC_ANNOTATION_NAME);

        AnnotationKeyRegistryService mock = mock(AnnotationKeyRegistryService.class);
        when(mock.findAnnotationKey(anyInt())).thenReturn(rpcUrlAnnotationKey);
        when(mock.findAnnotationKeyByName(anyString())).thenReturn(rpcUrlAnnotationKey);
        when(mock.findApiErrorCode(anyInt())).thenReturn(rpcUrlAnnotationKey);
        return mock;
    }

    private static final String DEFAULT_SERVICE = Service.DEFAULT.getServiceName();

    private static FilterDescriptor.Node newFromNode(String applicationName, String serviceType, String agentId) {
        return new FilterDescriptor.Node(FilterDescriptor.Node.NodeType.FROM, DEFAULT_SERVICE, applicationName, serviceType, agentId);
    }

    private static FilterDescriptor.Node newToNode(String applicationName, String serviceType, String agentId) {
        return new FilterDescriptor.Node(FilterDescriptor.Node.NodeType.TO, DEFAULT_SERVICE, applicationName, serviceType, agentId);
    }

    private static FilterDescriptor.Node newSelfNode() {
        return new FilterDescriptor.Node(FilterDescriptor.Node.NodeType.SELF, DEFAULT_SERVICE, null, null, null);
    }

    private static SpanBo newSpanBo(String applicationName) {
        SpanOwner owner = new SpanOwner();
        owner.setApplicationName(applicationName);
        return new SpanBo(TraceSourceType.PINPOINT, owner);
    }

    private static SpanBo newSpanBo(String applicationName, String agentId) {
        SpanOwner owner = new SpanOwner();
        owner.setApplicationName(applicationName);
        owner.setAgentId(agentId);
        return new SpanBo(TraceSourceType.PINPOINT, owner);
    }

    @Test
    public void fromToFilterTest() {
        ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final int tomcatServiceType = tomcat.getCode();

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode("APP_B", tomcat.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = new FilterDescriptor.ResponseTime(null, null);

        FilterDescriptor.Option option = new FilterDescriptor.Option(null, null);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);


        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        SpanBo fromSpanBo = newSpanBo("APP_A", "AGENT_A");
        fromSpanBo.setServiceType(tomcatServiceType);
        fromSpanBo.setSpanId(100);

        SpanBo toSpanBO = newSpanBo("APP_B", "AGENT_B");
        toSpanBO.setServiceType(tomcatServiceType);
        toSpanBO.setParentSpanId(100);

        SpanBo spanBoC = newSpanBo("APP_C", "AGENT_C");
        spanBoC.setServiceType(tomcatServiceType);

        Assertions.assertTrue(linkFilter.include(List.of(fromSpanBo, toSpanBO)));
        Assertions.assertFalse(linkFilter.include(List.of(fromSpanBo, spanBoC)));

    }

    @Test
    public void fromToFilterAgentTest() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final int tomcatServiceType = tomcat.getCode();

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), "AGENT_A");
        FilterDescriptor.Node toNode = newToNode("APP_B", tomcat.getName(), "AGENT_B");
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = new FilterDescriptor.Option(null, null);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        SpanBo fromSpanBo = newSpanBo("APP_A", "AGENT_A");
        fromSpanBo.setServiceType(tomcatServiceType);
        fromSpanBo.setSpanId(100);

        SpanBo toSpanBO = newSpanBo("APP_B", "AGENT_B");
        toSpanBO.setServiceType(tomcatServiceType);
        toSpanBO.setParentSpanId(100);

        SpanBo spanBoC = newSpanBo("APP_C", "AGENT_C");
        spanBoC.setServiceType(tomcatServiceType);

        Assertions.assertTrue(linkFilter.include(List.of(fromSpanBo, toSpanBO)));
        Assertions.assertFalse(linkFilter.include(List.of(fromSpanBo, spanBoC)));
    }

    @Test
    public void userToWasFilter() {
        final ServiceType user = serviceTypeRegistryService.findServiceTypeByName(USER_TYPE_NAME);
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);

        FilterDescriptor.Node fromNode = newFromNode("USER", user.getName(), null);
        FilterDescriptor.Node toNode = newToNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.Option option = new FilterDescriptor.Option(null, null);
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        SpanBo user_appA = newSpanBo("APP_A");
        user_appA.setSpanId(1);
        user_appA.setParentSpanId(-1);
        user_appA.setApplicationServiceType(tomcat.getCode());
        SpanBo appA_appB = newSpanBo("APP_B");
        appA_appB.setSpanId(2);
        appA_appB.setParentSpanId(1);
        appA_appB.setApplicationServiceType(tomcat.getCode());
        SpanBo appB_appA = newSpanBo("APP_A");
        appB_appA.setSpanId(3);
        appB_appA.setParentSpanId(2);
        appB_appA.setApplicationServiceType(tomcat.getCode());

        Assertions.assertTrue(linkFilter.include(List.of(user_appA)));
        Assertions.assertFalse(linkFilter.include(List.of(appA_appB)));
        Assertions.assertFalse(linkFilter.include(List.of(appB_appA)));
        Assertions.assertTrue(linkFilter.include(List.of(user_appA, appA_appB, appB_appA)));
    }

    private LinkFilter newLinkFilter(FilterDescriptor descriptor, FilterHint hint) {
        return new LinkFilter(descriptor, hint, serviceTypeRegistryService, annotationKeyRegistryService);
    }

    @Test
    public void wasToUnknownFilter() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final ServiceType unknown = serviceTypeRegistryService.findServiceTypeByName(UNKNOWN_TYPE_NAME);

        final String rpcHost = "some.domain.name";
        final String rpcUrl = "http://" + rpcHost + "/some/test/path";
        final String urlPattern = "/some/test/**";

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode(rpcHost, unknown.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.Option option = new FilterDescriptor.Option(encodeUrl(urlPattern), null);
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        // Reject - no rpc span event
        SpanBo spanBo = newSpanBo("APP_A");
        spanBo.setSpanId(1);
        spanBo.setParentSpanId(-1);
        spanBo.setApplicationServiceType(tomcat.getCode());
        Assertions.assertFalse(linkFilter.include(List.of(spanBo)));

        // Accept - has matching rpc span event
        AnnotationBo rpcAnnotation = AnnotationBo.of(RPC_ANNOTATION_CODE, rpcUrl);
        SpanEventBo rpcSpanEvent = new SpanEventBo();
        rpcSpanEvent.setServiceType(RPC_TYPE_CODE);
        rpcSpanEvent.setDestinationId(rpcHost);
        rpcSpanEvent.setAnnotationBoList(List.of(rpcAnnotation));
        spanBo.addSpanEvent(rpcSpanEvent);
        Assertions.assertTrue(linkFilter.include(List.of(spanBo)));
    }

    @Test
    public void wasToWasFilter_perfectMatch() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode("APP_B", tomcat.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = new FilterDescriptor.Option(null, null);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        // Accept - perfect match
        SpanBo user_appA = newSpanBo("APP_A");
        user_appA.setSpanId(1);
        user_appA.setParentSpanId(-1);
        user_appA.setApplicationServiceType(tomcat.getCode());
        SpanBo appA_appB = newSpanBo("APP_B");
        appA_appB.setSpanId(2);
        appA_appB.setParentSpanId(1);
        appA_appB.setApplicationServiceType(tomcat.getCode());
        Assertions.assertTrue(linkFilter.include(List.of(user_appA, appA_appB)));
    }

    @Test
    public void wasToWasFilter_noMatch() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode("APP_B", tomcat.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = new FilterDescriptor.Option(null, null);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        // Reject - fromNode different
        SpanBo user_appC = newSpanBo("APP_C");
        user_appC.setSpanId(1);
        user_appC.setParentSpanId(-1);
        user_appC.setApplicationServiceType(tomcat.getCode());
        SpanBo appC_appB = newSpanBo("APP_B");
        appC_appB.setSpanId(2);
        appC_appB.setParentSpanId(1);
        appC_appB.setApplicationServiceType(tomcat.getCode());
        Assertions.assertFalse(linkFilter.include(List.of(user_appC, appC_appB)));

        // Reject - toNode different
        SpanBo user_appA = newSpanBo("APP_A");
        user_appA.setSpanId(1);
        user_appA.setParentSpanId(-1);
        user_appA.setApplicationServiceType(tomcat.getCode());
        SpanBo appA_appC = newSpanBo("APP_C");
        appA_appC.setSpanId(2);
        appA_appC.setParentSpanId(1);
        appA_appC.setApplicationServiceType(tomcat.getCode());
        Assertions.assertFalse(linkFilter.include(List.of(user_appA, appA_appC)));
    }

    @Test
    public void wasToWasFilter_noMatch_missingReceivingSpan() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);

        final String rpcHost = "some.domain.name";
        final String rpcUrl = "http://" + rpcHost + "/some/test/path";

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode("APP_B", tomcat.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = mock(FilterDescriptor.Option.class);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);


        FilterHint emptyHint = new FilterHint(Collections.emptyList());
        FilterHint unmatchingHint = new FilterHint(List.of(
                new RpcHint("APP_B", List.of(
                        new RpcType("different.domain.name", RPC_TYPE_CODE)))));
        FilterHint matchingHint = new FilterHint(List.of(
                new RpcHint("APP_B", List.of(
                        new RpcType(rpcHost, RPC_TYPE_CODE)))));

        LinkFilter emptyHintLinkFilter = newLinkFilter(descriptor, emptyHint);
        LinkFilter unmatchingHintLinkFilter = newLinkFilter(descriptor, unmatchingHint);
        LinkFilter matchingHintLinkFilter = newLinkFilter(descriptor, matchingHint);
        logger.debug("emptyHintLinkFilter : {}", emptyHintLinkFilter.toString());
        logger.debug("unmatchingHintLinkFilter : {}", unmatchingHintLinkFilter.toString());
        logger.debug("matchingHintLinkFilter : {}", matchingHintLinkFilter.toString());

        SpanBo fromSpan = newSpanBo("APP_A");
        fromSpan.setSpanId(1);
        fromSpan.setParentSpanId(-1);
        fromSpan.setApplicationServiceType(tomcat.getCode());
        AnnotationBo rpcAnnotation = AnnotationBo.of(RPC_ANNOTATION_CODE, rpcUrl);
        SpanEventBo rpcSpanEvent = new SpanEventBo();
        rpcSpanEvent.setServiceType(RPC_TYPE_CODE);
        rpcSpanEvent.setDestinationId(rpcHost);
        rpcSpanEvent.setAnnotationBoList(List.of(rpcAnnotation));
        fromSpan.addSpanEvent(rpcSpanEvent);
        // Reject - filter hint empty
        Assertions.assertFalse(emptyHintLinkFilter.include(List.of(fromSpan)));
        // Reject - filter hint does not match
        Assertions.assertFalse(unmatchingHintLinkFilter.include(List.of(fromSpan)));
        // Accept - filter hint matches
        Assertions.assertTrue(matchingHintLinkFilter.include(List.of(fromSpan)));

        // Check rpc url as well
        final String unmatchingUrlPattern = "/other/test/**";
        final String matchingUrlPattern = "/some/test/**";
        // Reject - url pattern does not match
        when(option.getUrlPattern()).thenReturn(unmatchingUrlPattern);
        LinkFilter matchingHintLinkFilterWithUnmatchingUrlPattern = newLinkFilter(descriptor, matchingHint);
        Assertions.assertFalse(matchingHintLinkFilterWithUnmatchingUrlPattern.include(List.of(fromSpan)));
        // Accept - url pattern matches
        when(option.getUrlPattern()).thenReturn(matchingUrlPattern);
        LinkFilter matchingHintLinkFilterWithMatchingUrlPattern = newLinkFilter(descriptor, matchingHint);
        Assertions.assertTrue(matchingHintLinkFilterWithMatchingUrlPattern.include(List.of(fromSpan)));
    }

    @Test
    public void wasToBackendFilter() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final ServiceType backend = serviceTypeRegistryService.findServiceTypeByName(BACKEND_TYPE_NAME);

        final String destinationA = "BACKEND_A";
        final String destinationB = "BACKEND_B";

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode(destinationA, backend.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = mock(FilterDescriptor.Option.class);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        SpanBo matchingSpan = newSpanBo("APP_A");
        matchingSpan.setApplicationServiceType(tomcat.getCode());
        SpanEventBo spanEventDestinationA = new SpanEventBo();
        spanEventDestinationA.setDestinationId(destinationA);
        spanEventDestinationA.setServiceType(BACKEND_TYPE_CODE);
        matchingSpan.addSpanEvent(spanEventDestinationA);
        Assertions.assertTrue(linkFilter.include(List.of(matchingSpan)));

        SpanBo unmatchingSpan = newSpanBo("APP_A");
        unmatchingSpan.setApplicationServiceType(tomcat.getCode());
        SpanEventBo spanEventDestinationB = new SpanEventBo();
        spanEventDestinationB.setDestinationId(destinationB);
        spanEventDestinationB.setServiceType(BACKEND_TYPE_CODE);
        unmatchingSpan.addSpanEvent(spanEventDestinationB);
        Assertions.assertFalse(linkFilter.include(List.of(unmatchingSpan)));

        Assertions.assertTrue(linkFilter.include(List.of(matchingSpan, unmatchingSpan)));

        SpanBo bothSpan = newSpanBo("APP_A");
        bothSpan.setApplicationServiceType(tomcat.getCode());
        bothSpan.addSpanEventBoList(List.of(spanEventDestinationA, spanEventDestinationB));
        Assertions.assertTrue(linkFilter.include(List.of(bothSpan)));
    }

    @Test
    public void wasToQueueFilter() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final ServiceType messageQueue = serviceTypeRegistryService.findServiceTypeByName(MESSAGE_QUEUE_TYPE_NAME);

        final String messageQueueA = "QUEUE_A";
        final String messageQueueB = "QUEUE_B";

        FilterDescriptor.Node fromNode = newFromNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node toNode = newToNode(messageQueueA, messageQueue.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = mock(FilterDescriptor.Option.class);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        SpanBo matchingSpan = newSpanBo("APP_A");
        matchingSpan.setApplicationServiceType(tomcat.getCode());
        SpanEventBo spanEventDestinationA = new SpanEventBo();
        spanEventDestinationA.setDestinationId(messageQueueA);
        spanEventDestinationA.setServiceType(MESSAGE_QUEUE_TYPE_CODE);
        matchingSpan.addSpanEvent(spanEventDestinationA);
        Assertions.assertTrue(linkFilter.include(List.of(matchingSpan)));

        SpanBo unmatchingSpan = newSpanBo("APP_A");
        unmatchingSpan.setApplicationServiceType(tomcat.getCode());
        SpanEventBo spanEventDestinationB = new SpanEventBo();
        spanEventDestinationB.setDestinationId(messageQueueB);
        spanEventDestinationB.setServiceType(MESSAGE_QUEUE_TYPE_CODE);
        unmatchingSpan.addSpanEvent(spanEventDestinationB);
        Assertions.assertFalse(linkFilter.include(List.of(unmatchingSpan)));

        Assertions.assertTrue(linkFilter.include(List.of(matchingSpan, unmatchingSpan)));

        SpanBo bothSpan = newSpanBo("APP_A");
        bothSpan.setApplicationServiceType(tomcat.getCode());
        bothSpan.addSpanEventBoList(List.of(spanEventDestinationA, spanEventDestinationB));
        Assertions.assertTrue(linkFilter.include(List.of(bothSpan)));
    }

    @Test
    public void queueToWasFilter() {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final ServiceType messageQueue = serviceTypeRegistryService.findServiceTypeByName(MESSAGE_QUEUE_TYPE_NAME);

        final String messageQueueA = "QUEUE_A";
        final String messageQueueB = "QUEUE_B";

        FilterDescriptor.Node fromNode = newFromNode(messageQueueA, messageQueue.getName(), null);
        FilterDescriptor.Node toNode = newToNode("APP_A", tomcat.getName(), null);
        FilterDescriptor.Node selfNode = newSelfNode();
        FilterDescriptor.ResponseTime responseTime = FilterDescriptor.ResponseTime.of(null, null);
        FilterDescriptor.Option option = mock(FilterDescriptor.Option.class);
        FilterDescriptor descriptor = new FilterDescriptor(fromNode, toNode, selfNode, responseTime, option);

        FilterHint hint = new FilterHint(Collections.emptyList());

        LinkFilter linkFilter = newLinkFilter(descriptor, hint);
        logger.debug("{}", linkFilter);

        SpanBo matchingSpan = newSpanBo("APP_A");
        matchingSpan.setApplicationServiceType(tomcat.getCode());
        matchingSpan.setAcceptorHost(messageQueueA);
        Assertions.assertTrue(linkFilter.include(List.of(matchingSpan)));

        SpanBo unmatchingSpan = newSpanBo("APP_A");
        unmatchingSpan.setApplicationServiceType(tomcat.getCode());
        unmatchingSpan.setAcceptorHost(messageQueueB);
        Assertions.assertFalse(linkFilter.include(List.of(unmatchingSpan)));
    }

    private String encodeUrl(String string) {
        byte[] encode = Base64.getEncoder().encode(string.getBytes(StandardCharsets.UTF_8));
        return new String(encode, StandardCharsets.UTF_8);
    }


    // WAS -> LLM: a call matches on the span event that completes it, with the call's elapsed time and status, as the
    // server map records the call's link (LlmCallCompletion)

    private static final ServiceType OPENAI = ServiceTypeFactory.of(3100, "OPENAI",
            ServiceTypeProperty.TERMINAL, ServiceTypeProperty.RECORD_STATISTICS, ServiceTypeProperty.INCLUDE_DESTINATION_ID);
    private static final ServiceType OPENAI_INTERNAL = ServiceTypeFactory.of(3101, "OPENAI_INTERNAL", "OPENAI");
    private static final String LLM_DESTINATION = "api.openai.com";

    private LinkFilter newLlmLinkFilter(String toApplicationName, Long fromResponseTime, Long toResponseTime, Boolean includeException) {
        final ServiceType tomcat = serviceTypeRegistryService.findServiceTypeByName(TOMCAT_TYPE_NAME);
        final ServiceTypeRegistryService registry = mock(ServiceTypeRegistryService.class);
        when(registry.findServiceType(tomcat.getCode())).thenReturn(tomcat);
        when(registry.findServiceType(OPENAI.getCode())).thenReturn(OPENAI);
        when(registry.findServiceType(OPENAI_INTERNAL.getCode())).thenReturn(OPENAI_INTERNAL);
        // as ServiceTypeRegistry: the desc lookup holds only the RECORD_STATISTICS and ALIAS types
        when(registry.findDesc(tomcat.getDesc())).thenReturn(List.of(tomcat));
        when(registry.findDesc(OPENAI.getDesc())).thenReturn(List.of(OPENAI));

        FilterDescriptor descriptor = new FilterDescriptor(
                newFromNode("APP_A", tomcat.getName(), null),
                newToNode(toApplicationName, OPENAI.getName(), null),
                newSelfNode(),
                new FilterDescriptor.ResponseTime(fromResponseTime, toResponseTime),
                new FilterDescriptor.Option(null, includeException));
        return new LinkFilter(descriptor, new FilterHint(Collections.emptyList()), registry, annotationKeyRegistryService);
    }

    private static SpanEventBo newLlmEvent(ServiceType type, int endElapsed, AnnotationBo... annotations) {
        SpanEventBo event = new SpanEventBo();
        event.setServiceType(type.getCode());
        event.setDestinationId(LLM_DESTINATION);
        event.setEndPoint(LLM_DESTINATION + ":443");
        event.setEndElapsed(endElapsed);
        for (AnnotationBo annotation : annotations) {
            event.addAnnotation(annotation);
        }
        return event;
    }

    private static AnnotationBo provider() {
        return AnnotationBo.of(AnnotationKey.GEN_AI_PROVIDER_NAME.getCode(), "openai");
    }

    private static AnnotationBo status(String status) {
        return AnnotationBo.of(AnnotationKey.GEN_AI_STATUS.getCode(), status);
    }

    private static AnnotationBo duration(double seconds) {
        return AnnotationBo.of(AnnotationKey.GEN_AI_CLIENT_OPERATION_DURATION.getCode(), seconds);
    }

    private static SpanBo newLlmSpan(SpanEventBo... events) {
        SpanBo span = newSpanBo("APP_A", "AGENT_A");
        span.setApplicationServiceType(TOMCAT_TYPE_CODE);
        span.addSpanEventBoList(List.of(events));
        return span;
    }

    private static SpanChunkBo newSpanChunk(SpanEventBo... events) {
        SpanChunkBo spanChunk = new SpanChunkBo();
        spanChunk.getSpanOwner().setAgentId("AGENT_A");
        spanChunk.getSpanOwner().setApplicationName("APP_A");
        spanChunk.addSpanEventBoList(List.of(events));
        return spanChunk;
    }

    @Test
    public void wasToLlmFilterMatchesACallOnItsCompletionEvent() {
        // an asynchronous call of 6 s: its request event ends when the future is returned
        SpanBo asynchronousCall = newLlmSpan(newLlmEvent(OPENAI, 1));
        asynchronousCall.addSpanChunkBo(newSpanChunk(
                newLlmEvent(OPENAI_INTERNAL, 1, provider(), status("completed"), duration(6.0))));
        // a synchronous call of 50 ms
        SpanBo synchronousCall = newLlmSpan(newLlmEvent(OPENAI, 50, provider(), status("completed")));

        assertThat(newLlmLinkFilter(LLM_DESTINATION, null, null, null).include(List.of(asynchronousCall))).isTrue();
        // the 5s~15s bar of the link
        LinkFilter slowFilter = newLlmLinkFilter(LLM_DESTINATION, 5001L, 15000L, null);
        assertThat(slowFilter.include(List.of(asynchronousCall))).isTrue();
        assertThat(slowFilter.include(List.of(synchronousCall))).isFalse();
        // the 5s bar: not the asynchronous call, whose request event takes 1 ms
        LinkFilter fastFilter = newLlmLinkFilter(LLM_DESTINATION, 0L, 5000L, null);
        assertThat(fastFilter.include(List.of(asynchronousCall))).isFalse();
        assertThat(fastFilter.include(List.of(synchronousCall))).isTrue();
    }

    @Test
    public void wasToLlmFilterMatchesAFailedCallOnItsCompletionEvent() {
        // the future failed: an error status, no exception on either event
        SpanBo failedCall = newLlmSpan(newLlmEvent(OPENAI, 1));
        failedCall.addSpanChunkBo(newSpanChunk(
                newLlmEvent(OPENAI_INTERNAL, 1, provider(), status("error"), duration(0.75))));

        assertThat(newLlmLinkFilter(LLM_DESTINATION, null, null, true).include(List.of(failedCall))).isTrue();
        assertThat(newLlmLinkFilter(LLM_DESTINATION, null, null, false).include(List.of(failedCall))).isFalse();
    }

    @Test
    public void wasToLlmFilterMatchesTheUnknownLlmNode() {
        // a client whose base URL has no host records no destination; the stream is read on the caller's thread
        SpanEventBo request = newLlmEvent(OPENAI, 300);
        request.setDestinationId(null);
        SpanEventBo completion = newLlmEvent(OPENAI_INTERNAL, 1, provider(), status("completed"), duration(1.0));
        completion.setDestinationId(null);
        SpanBo span = newLlmSpan(request, completion);

        assertThat(newLlmLinkFilter("UNKNOWN_LLM", null, null, null).include(List.of(span))).isTrue();
    }
}
