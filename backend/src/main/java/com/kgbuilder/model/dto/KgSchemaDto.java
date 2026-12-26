package com.kgbuilder.model.dto;

import java.util.ArrayList;
import java.util.List;

public class KgSchemaDto {

    private List<EntityTypeDef> entityTypes = new ArrayList<>();
    private List<RelationTypeDef> relationTypes = new ArrayList<>();

    public List<EntityTypeDef> getEntityTypes() { return entityTypes; }
    public void setEntityTypes(List<EntityTypeDef> entityTypes) { this.entityTypes = entityTypes != null ? entityTypes : new ArrayList<>(); }
    public List<RelationTypeDef> getRelationTypes() { return relationTypes; }
    public void setRelationTypes(List<RelationTypeDef> relationTypes) { this.relationTypes = relationTypes != null ? relationTypes : new ArrayList<>(); }

    public static class EntityTypeDef {
        private String label;
        private String displayName;
        private String primaryKey = "name";
        private String description = "";
        private boolean inferredByCommonsense = false;
        private boolean grounded = true;
        private boolean userConfirmed = false;
        private String evidenceNote = "";
        private List<PropertyDef> properties = new ArrayList<>();

        public EntityTypeDef() {}

        public EntityTypeDef(String label, String displayName, String primaryKey, String description, List<PropertyDef> properties) {
            this.label = label;
            this.displayName = displayName;
            this.primaryKey = primaryKey;
            this.description = description;
            this.properties = properties != null ? properties : new ArrayList<>();
        }

        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getPrimaryKey() { return primaryKey; }
        public void setPrimaryKey(String primaryKey) { this.primaryKey = primaryKey; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isInferredByCommonsense() { return inferredByCommonsense; }
        public void setInferredByCommonsense(boolean inferredByCommonsense) { this.inferredByCommonsense = inferredByCommonsense; }
        public boolean isGrounded() { return grounded; }
        public void setGrounded(boolean grounded) { this.grounded = grounded; }
        public boolean isUserConfirmed() { return userConfirmed; }
        public void setUserConfirmed(boolean userConfirmed) { this.userConfirmed = userConfirmed; }
        public String getEvidenceNote() { return evidenceNote; }
        public void setEvidenceNote(String evidenceNote) { this.evidenceNote = evidenceNote; }
        public List<PropertyDef> getProperties() { return properties; }
        public void setProperties(List<PropertyDef> properties) { this.properties = properties != null ? properties : new ArrayList<>(); }
    }

    public static class PropertyDef {
        private String name;
        private String type = "STRING";
        private boolean required = false;
        private String description = "";
        private boolean inferredByCommonsense = false;

        public PropertyDef() {}

        public PropertyDef(String name, String type, boolean required, String description) {
            this.name = name;
            this.type = type;
            this.required = required;
            this.description = description;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isInferredByCommonsense() { return inferredByCommonsense; }
        public void setInferredByCommonsense(boolean inferredByCommonsense) { this.inferredByCommonsense = inferredByCommonsense; }
    }

    public static class RelationTypeDef {
        private String type;
        private String displayName;
        private String sourceLabel;
        private String targetLabel;
        private String description = "";
        private boolean grounded = true;
        private boolean userConfirmed = false;
        private List<PropertyDef> properties = new ArrayList<>();

        public RelationTypeDef() {}

        public RelationTypeDef(String type, String displayName, String sourceLabel, String targetLabel, String description) {
            this.type = type;
            this.displayName = displayName;
            this.sourceLabel = sourceLabel;
            this.targetLabel = targetLabel;
            this.description = description;
        }

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getSourceLabel() { return sourceLabel; }
        public void setSourceLabel(String sourceLabel) { this.sourceLabel = sourceLabel; }
        public String getTargetLabel() { return targetLabel; }
        public void setTargetLabel(String targetLabel) { this.targetLabel = targetLabel; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isGrounded() { return grounded; }
        public void setGrounded(boolean grounded) { this.grounded = grounded; }
        public boolean isUserConfirmed() { return userConfirmed; }
        public void setUserConfirmed(boolean userConfirmed) { this.userConfirmed = userConfirmed; }
        public List<PropertyDef> getProperties() { return properties; }
        public void setProperties(List<PropertyDef> properties) { this.properties = properties != null ? properties : new ArrayList<>(); }
    }
}
