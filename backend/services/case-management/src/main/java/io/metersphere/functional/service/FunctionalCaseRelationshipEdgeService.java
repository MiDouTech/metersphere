/**
 * @filename:FunctionalCaseRelationshipEdgeServiceImpl 2023年5月17日
 * @project ms  V3.x
 * Copyright(c) 2018 wx Co. Ltd.
 * All right reserved.
 */
package io.metersphere.functional.service;


import io.metersphere.functional.domain.FunctionalCaseRelationshipEdge;
import io.metersphere.functional.domain.FunctionalCaseRelationshipEdgeExample;
import io.metersphere.functional.dto.FunctionalCaseRelationshipDTO;
import io.metersphere.functional.mapper.ExtFunctionalCaseRelationshipEdgeMapper;
import io.metersphere.functional.mapper.FunctionalCaseRelationshipEdgeMapper;
import io.metersphere.functional.request.RelationshipAddRequest;
import io.metersphere.functional.request.RelationshipDeleteRequest;
import io.metersphere.functional.request.RelationshipRequest;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.Translator;
import io.metersphere.system.dto.RelationshipEdgeDTO;
import io.metersphere.system.uid.IDGenerator;
import io.metersphere.system.utils.RelationshipEdgeUtils;
import jakarta.annotation.Resource;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Collections;
import java.util.stream.Collectors;


@Service
public class FunctionalCaseRelationshipEdgeService {

    @Resource
    private FunctionalCaseRelationshipEdgeMapper functionalCaseRelationshipEdgeMapper;
    @Resource
    private ExtFunctionalCaseRelationshipEdgeMapper extFunctionalCaseRelationshipEdgeMapper;



    @Resource
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    public List<String> getExcludeIds(String id) {
        List<FunctionalCaseRelationshipEdge> relationshipEdges = getRelationshipEdges(id);
        List<String> ids = relationshipEdges.stream().map(FunctionalCaseRelationshipEdge::getTargetId).collect(Collectors.toList());
        ids.addAll(relationshipEdges.stream().map(FunctionalCaseRelationshipEdge::getSourceId).collect(Collectors.toList()));
        ids.add(id);
        List<String> list = ids.stream().distinct().toList();
        return list;
    }

    private List<FunctionalCaseRelationshipEdge> getRelationshipEdges(String id) {
        FunctionalCaseRelationshipEdgeExample example = new FunctionalCaseRelationshipEdgeExample();
        example.createCriteria()
                .andSourceIdEqualTo(id);
        example.or(
                example.createCriteria()
                        .andTargetIdEqualTo(id)
        );
        return functionalCaseRelationshipEdgeMapper.selectByExample(example);
    }


    /**
     * 添加前后置用例
     *
     * @param request request
     * @param ids     ids
     */
    @org.springframework.transaction.annotation.Transactional
    public void add(RelationshipAddRequest request, List<String> ids, String userId) {
        var members = new TreeSet<>(ids);
        if (members.isEmpty() || !members.add(request.getId()) || !Set.of("PRE","POST").contains(request.getType()))
            throw new MSException("用例关联方向或目标无效");
        var args = new ArrayList<Object>();
        args.add(request.getProjectId());
        args.addAll(members);
        String slots = String.join(",", Collections.nCopies(members.size(), "?"));
        var locked = jdbc.queryForList("SELECT id FROM functional_case WHERE project_id=? AND deleted=0 AND id IN ("
                + slots + ") ORDER BY id FOR UPDATE", String.class, args.toArray());
        if (!members.equals(new TreeSet<>(locked))) throw new MSException("关联用例不可用，请刷新后重试");
        var existing = getExistRelationshipEdges(ids, request.getId());
        Set<String> connected = new HashSet<>();
        boolean pre = "PRE".equals(request.getType());
        for (var edge : existing) {
            if (request.getId().equals(pre ? edge.getSourceId() : edge.getTargetId())) {
                connected.add(pre ? edge.getTargetId() : edge.getSourceId());
            }
        }
        List<String> pending = ids.stream().distinct().filter(id -> !connected.contains(id)).toList();
        if (pending.isEmpty()) return;
        String graphId = existing.isEmpty() ? IDGenerator.nextStr() : existing.getFirst().getGraphId();
        var graph = new ArrayList<RelationshipEdgeDTO>();
        existing.forEach(edge -> graph.add(new RelationshipEdgeDTO(edge.getSourceId(),edge.getTargetId())));
        var additions = new ArrayList<FunctionalCaseRelationshipEdge>();
        for (String id : pending) {
            var edge = createRelationshipEdge(pre ? request.getId() : id, pre ? id : request.getId(), graphId, userId);
            additions.add(edge);
            graph.add(new RelationshipEdgeDTO(edge.getSourceId(),edge.getTargetId()));
        }
        RelationshipEdgeUtils.checkEdge(graph);
        // Reuse the first graph and only rewrite other components when merging them.
        for (var edge : existing) {
            if (!graphId.equals(edge.getGraphId())) {
                edge.setGraphId(graphId);
                functionalCaseRelationshipEdgeMapper.updateByPrimaryKey(edge);
            }
        }
        additions.forEach(functionalCaseRelationshipEdgeMapper::insert);
    }

    /**
     * 获取已经存在的依赖关系图
     *
     * @param ids
     * @param id
     * @return
     */
    private List<FunctionalCaseRelationshipEdge> getExistRelationshipEdges(List<String> ids, String id) {
        List<String> graphNodes = new ArrayList<>();
        graphNodes.add(id);
        graphNodes.addAll(ids);
        List<String> graphIds = extFunctionalCaseRelationshipEdgeMapper.getGraphIds(graphNodes);
        if (CollectionUtils.isEmpty(graphIds)) {
            return new ArrayList<>();
        }
        FunctionalCaseRelationshipEdgeExample example = new FunctionalCaseRelationshipEdgeExample();
        example.createCriteria()
                .andGraphIdIn(graphIds);

        return functionalCaseRelationshipEdgeMapper.selectByExample(example);
    }


    private FunctionalCaseRelationshipEdge createRelationshipEdge(String sourceId, String targetId, String graphId, String userId) {
        FunctionalCaseRelationshipEdge edge = new FunctionalCaseRelationshipEdge();
        edge.setId(IDGenerator.nextStr());
        edge.setSourceId(sourceId);
        edge.setTargetId(targetId);
        edge.setGraphId(graphId);
        edge.setCreateUser(userId);
        edge.setCreateTime(System.currentTimeMillis());
        edge.setUpdateTime(System.currentTimeMillis());
        return edge;
    }

    public List<FunctionalCaseRelationshipDTO> getFunctionalCasePage(RelationshipRequest request) {
        List<FunctionalCaseRelationshipDTO> list = extFunctionalCaseRelationshipEdgeMapper.list(request, request.getSortString("id", "fc"));
        if (CollectionUtils.isEmpty(list)) {
            return new ArrayList<>();
        }
        return list;
    }


    @org.springframework.transaction.annotation.Transactional
    public void delete(RelationshipDeleteRequest request) {
        checkResource(request);
        RelationshipEdgeUtils.updateGraphId(request.getId(), extFunctionalCaseRelationshipEdgeMapper::getGraphId, extFunctionalCaseRelationshipEdgeMapper::getEdgeByGraphId, extFunctionalCaseRelationshipEdgeMapper::update);
        functionalCaseRelationshipEdgeMapper.deleteByPrimaryKey(request.getId());
    }

    private void checkResource(RelationshipDeleteRequest request) {
        var projects = jdbc.queryForList("""
                SELECT s.project_id FROM functional_case_relationship_edge e
                JOIN functional_case s ON s.id=e.source_id
                JOIN functional_case t ON t.id=e.target_id AND t.project_id=s.project_id
                WHERE e.id=? FOR UPDATE
                """, String.class, request.getId());
        if (projects.size()!=1) throw new MSException("关联用例不可用，请刷新后重试");
        FunctionalCaseRelationshipEdgeExample example = new FunctionalCaseRelationshipEdgeExample();
        FunctionalCaseRelationshipEdgeExample.Criteria criteria = example.createCriteria();
        criteria.andIdEqualTo(request.getId());
        if(StringUtils.equalsIgnoreCase(request.getType(), "PRE")){
            criteria.andTargetIdEqualTo(request.getCaseId());
        }else {
            criteria.andSourceIdEqualTo(request.getCaseId());
        }

        if(functionalCaseRelationshipEdgeMapper.countByExample(example) == 0){
            throw new MSException(Translator.get("resource_not_exist"));
        }
    }


}
